"""Extracts what the Filter Review screen needs from a DataFlash log into a small on-disk cache.

SPDX-License-Identifier: GPL-3.0-only
The data selection and segmentation rules follow ArduPilot WebTools FilterReview.js (GPL-3.0),
commit 3e58f09. See android/app/src/main/java/com/yottec/uavlog/filter/NOTICE.md.

Cache layout: index.tsv (tab separated lines) plus little-endian binary columns.
"""
import collections, math, mmap, os, re, struct, sys
from array import array
from .decoder import Log, HEAD, Cancelled

CACHE_VERSION = 2
US2S = 1 / 1000000
RAW_MAX_DT = 0.045
RC = {f"C{i}" for i in range(1, 33)}
WANT = {
    "GYR": ("I", "SampleUS", "GyrX", "GyrY", "GyrZ"), "ISBH": ("N", "type", "instance", "mul", "smp_cnt", "SampleUS", "smp_rate"),
    "ISBD": ("N", "seqno", "x", "y", "z"), "IMU": ("I", "GHz"), "PARM": ("TimeUS", "Name", "Value"),
    "VER": ("BU", "FV", "FWS"), "MSG": ("Message",), "UNIT": ("Id", "Label"), "FMTU": ("FmtType", "UnitIds"),
    "ATT": ("TimeUS", "Roll", "Pitch"), "RATE": ("TimeUS", "AOut"), "POS": ("TimeUS", "RelHomeAlt"), "CTUN": ("TimeUS", "ThO"),
    "RPM": ("TimeUS", "I", "Instance", "RPM", "H", "rpm1", "rpm2"), "ESC": ("TimeUS", "I", "Instance", "RPM"),
    "FTN1": ("TimeUS", "PkAvg"), "FTN2": ("TimeUS", "I", "Id", "PkX", "PkY", "EnX", "EnY"),
    "RCOU": ("TimeUS",) + tuple(RC), "RCO2": ("TimeUS",) + tuple(RC), "RCO3": ("TimeUS",) + tuple(RC),
    "BARO": ("TimeUS", "I", "Alt"), "BAT": ("TimeUS", "I", "Inst", "Instance", "Volt", "VoltR"),
    "FTNS": ("TimeUS", "I", "NF"), "FTN": ("TimeUS", "I", "NDn") + tuple(f"NF{i}" for i in range(1, 17)),
}
TEXT = set("nNZ")

def _read(data, progress=None, cancelled=None):
    """One pass over the log. Returns {message: {column: list or array}} and the decoder used."""
    log = Log(data)
    cols, plans, out = {}, {}, {}
    n, i, k = len(data), 0, 0
    while i + 3 <= n:
        t = data[i + 2]
        f = log.formats.get(t) if data[i:i + 2] == HEAD else None
        if not f:
            j = data.find(HEAD, i + 1); j = n if j < 0 else j
            log.bad_bytes += j - i; i = j; continue
        name, length, fmt, names = f
        if i + length > n:
            log.truncated = True; break
        k += 1
        if not k % 20000:
            if cancelled and cancelled(): raise Cancelled()
            if progress: progress(i / n)
        s = log._c.get(t)
        if s is None or (t != 128 and name not in WANT):
            i += length; continue
        v = s.unpack_from(data, i + 3)
        i += length
        if t == 128:
            row = {c: (x.split(b"\0")[0].decode("ascii", "replace") if isinstance(x, bytes) else x) for c, x in zip(names, v)}
            if row["Type"] != 128 and row["Length"] >= 3:
                log._define(row["Type"], row["Name"], row["Length"], row["Format"], row["Columns"].split(","))
                plans.pop(row["Type"], None)
            continue
        plan = plans.get(t)
        if plan is None:
            keep = WANT[name]
            plan = plans[t] = []
            m = out.setdefault(name, {})
            for pos, (c, key) in enumerate(zip(fmt, names)):
                if key not in keep: continue
                if key not in m:
                    # gyro samples are float32 in the log; keeping them that way halves their memory
                    m[key] = [] if c in TEXT or c == "a" else array("f" if name == "GYR" and c == "f" else "d")
                plan.append((pos, c, m[key]))
        for pos, c, dst in plan:
            x = v[pos]
            if c in TEXT: x = x.split(b"\0")[0].decode("ascii", "replace")
            elif c in "cCeE": x = x / 100
            dst.append(x)
    if progress: progress(1.0)
    return out, log

def _instance_column(msgs, log, name):
    """The column flagged '#' (instance) by UNIT/FMTU, as the official parser does."""
    u, f = msgs.get("UNIT"), msgs.get("FMTU")
    if not u or not f: return None
    labels = {int(i) & 255: l for i, l in zip(u["Id"], u["Label"])}
    types = {t: (nm, cols) for t, (nm, _, _, cols) in log.formats.items()}
    for t, ids in zip(f["FmtType"], f["UnitIds"]):
        if int(t) in types and types[int(t)][0] == name:
            for col, unit in zip(types[int(t)][1], ids):
                if labels.get(ord(unit)) == "instance": return col
    return None

def _split_raw(time):
    """(start, end, rate) runs of continuously logged samples; end is exclusive."""
    segs, rate_sum, start, count = [], 0.0, 0, 0
    last = len(time) - 1
    for j in range(1, len(time)):
        count += 1
        gap = time[j] - time[j - 1]
        if gap * count > (time[j] - time[start]) * 5 or gap * US2S > RAW_MAX_DT or j == last:
            if count >= 64 and time[j - 1] > time[start]:
                segs.append((start, j, 1000000 / ((time[j - 1] - time[start]) / count)))
            start, count = j, 0
    return segs

class _Writer:
    def __init__(s, d):
        s.d = d; s.lines = []
    def line(s, *a):
        s.lines.append("\t".join(str(x).replace("\t", " ").replace("\n", " ") for x in a))
    def blob(s, name, arr):
        if sys.byteorder != "little": arr = array(arr.typecode, arr); arr.byteswap()
        with open(os.path.join(s.d, name), "wb") as f: arr.tofile(f)
    def series(s, name, values):
        s.blob(f"s_{name}.f64", values if isinstance(values, array) else array("d", values))
        s.line("series", name, len(values))
    def timed(s, prefix, msg, idx=None, **columns):
        t = msg.get("TimeUS")
        if not t: return
        ix = range(len(t)) if idx is None else idx
        have = {k: v for k, v in columns.items() if v in msg and len(msg[v]) == len(t)}
        s.series(prefix + ".t", [t[i] * US2S for i in ix])
        for k, v in have.items(): s.series(f"{prefix}.{k}", [msg[v][i] for i in ix])

def _by_instance(msg, col):
    groups = collections.defaultdict(lambda: array("i"))
    for i, v in enumerate(msg[col]): groups[int(v)].append(i)
    return dict(sorted(groups.items()))

def extract(path, out_dir, listener=None):
    """Writes the cache for one log. Returns out_dir."""
    os.makedirs(out_dir, exist_ok=True)
    index = os.path.join(out_dir, "index.tsv")
    if os.path.exists(index):
        with open(index, encoding="utf-8") as f:
            if f.readline().strip() == f"cache\t{CACHE_VERSION}": return out_dir
    progress = listener.progress if listener else None
    cancelled = listener.cancelled if listener else None
    with open(path, "rb") as fh:
        if os.fstat(fh.fileno()).st_size == 0: msgs, log = {}, Log(b"")
        else:
            with mmap.mmap(fh.fileno(), 0, access=mmap.ACCESS_READ) as mm:
                msgs, log = _read(mm, progress, cancelled)
    w = _Writer(out_dir)
    w.line("cache", CACHE_VERSION)
    first, last, changes = {}, {}, []
    parm = msgs.get("PARM", {})
    times = parm.get("TimeUS") or [0] * len(parm.get("Name", ()))
    for name, value, t in zip(parm.get("Name", ()), parm.get("Value", ()), times):
        if name in last and last[name] != value and not (math.isnan(value) and math.isnan(last[name])):
            changes.append((name, last[name], value, t * US2S))
        first.setdefault(name, value); last[name] = value
    for name in first:
        w.line("param", name, repr(first[name]), repr(last[name]))
    for name, old, new, t in changes:
        if name.startswith(("INS_", "MOT_", "Q_M_", "SERVO", "FRAME", "SCHED_")):
            w.line("change", name, repr(old), repr(new), repr(t))
    ver = msgs.get("VER", {})
    if ver.get("FV"): w.line("info", "fv", int(ver["FV"][0]))
    build = int(ver["BU"][0]) if ver.get("BU") else None
    fws = ver["FWS"][0] if ver.get("FWS") else None
    if fws is None:
        for m in msgs.get("MSG", {}).get("Message", ()):
            if re.match(r"Ardu\w+ V", m): fws = m; break
    if build is None and fws:
        build = next((v for k, v in (("ArduRover", 1), ("ArduCopter", 2), ("ArduPlane", 3)) if fws.startswith(k)), None)
    if build is not None: w.line("info", "build", build)
    if fws: w.line("info", "firmware", fws)
    if log.bad_bytes: w.line("warn", f"{log.bad_bytes} damaged bytes skipped")
    if log.truncated: w.line("warn", "final record truncated")

    gyr_ids = [last.get(n, 0) for n in ("INS_GYR_ID", "INS_GYR2_ID", "INS_GYR3_ID")]
    num_gyro = sum(1 for v in gyr_ids if v and v > 0)
    imu_rate = {}
    imu = msgs.get("IMU")
    if imu and imu.get("GHz") and imu.get("I"):
        for i, ids in _by_instance(imu, "I").items():
            if i < 3 and gyr_ids[i] > 0: imu_rate[i] = sum(imu["GHz"][j] for j in ids) / len(ids)

    def emit(kind, inst, sensor, post, segs, gyro_rate, known):
        """known: the log itself says whether these samples are before or after the filters."""
        if imu_rate.get(sensor) is not None: gyro_rate = max(imu_rate[sensor], gyro_rate)
        w.line("data", kind, inst, sensor, int(post), repr(gyro_rate), int(known))
        for sample_time, rate, start, count, scale in segs:
            w.line("seg", kind, inst, repr(sample_time), repr(rate), start, count, repr(scale))

    gyr = msgs.get("GYR")
    if gyr and gyr.get("GyrX"):
        opt = int(first.get("INS_RAW_LOG_OPT", 0))
        post, prepost = bool(opt & 4), bool(opt & 8)
        known = "INS_RAW_LOG_OPT" in first
        if not known: w.line("warn", "INS_RAW_LOG_OPT is not in the log: confirm whether the gyro data is pre or post filter")
        if post and prepost:
            post, known = False, False; w.line("warn", "Both post and pre+post raw logging options are set")
        if not num_gyro:
            known = known and not prepost
            w.line("warn", "INS_GYR_ID is not in the log: instance numbers are used as gyro numbers")
        for inst, ids in _by_instance(gyr, "I").items():
            sensor, is_post = (inst - num_gyro, True) if prepost and num_gyro and inst >= num_gyro else (inst, post)
            if not 0 <= sensor < 3: continue
            time = array("d", (gyr["SampleUS"][j] for j in ids))
            runs = _split_raw(time)
            if not runs: continue
            for axis, col in zip("xyz", ("GyrX", "GyrY", "GyrZ")):
                src, dst = gyr[col], array("f")
                segs, offset = [], 0
                for a, b, rate in runs:
                    dst.extend(src[j] for j in ids[a:b])
                    segs.append((time[a] * US2S, rate, offset, b - a, 1.0)); offset += b - a
                w.blob(f"raw_{inst}.{axis}", dst)
            bad = sum(1 for x in dst if not math.isfinite(x))
            for axis, col in (("x", "GyrX"), ("y", "GyrY")):
                bad += sum(1 for j in ids if not math.isfinite(gyr[col][j]))
            if bad: w.line("warn", f"gyro instance {inst}: {bad} invalid samples; windows containing them are skipped")
            emit("raw", inst, sensor, is_post, segs, sum(r for _, _, r in runs) / len(runs), known)

    isbh, isbd = msgs.get("ISBH"), msgs.get("ISBD")
    if isbh and isbd and isbd.get("N"):
        batches, d, total = collections.defaultdict(list), 0, len(isbd["N"])
        for h in range(len(isbh["N"])):
            if isbh["type"][h] != 1: continue
            seq, inst, count = isbh["N"][h], int(isbh["instance"][h]), int(isbh["smp_cnt"][h])
            j = d
            while j < total and isbd["N"][j] != seq: j += 1
            if j >= total: break
            need = count // 32
            got = 0
            while got < need and j + got < total and isbd["N"][j + got] == seq and isbd["seqno"][j + got] == got: got += 1
            d = j + got
            if d >= total: break   # as the official tool: a batch that ends the log is not used
            # The official tool rejects the whole log here; only the damaged batch is dropped instead.
            if got != need or count % 32 or not isbh["mul"][h]:
                w.line("warn", f"incomplete batch {int(seq)} dropped"); continue
            xyz = []
            for axis in "xyz":
                a = array("h")
                for blk in isbd[axis][j:j + need]: a.frombytes(blk)
                if sys.byteorder != "little": a.byteswap()
                xyz.append(a)
            batches[inst].append((isbh["SampleUS"][h] * US2S, isbh["smp_rate"][h], 1 / isbh["mul"][h], xyz))
        if batches:
            opt = int(first.get("INS_LOG_BAT_OPT", 0))
            sensor_rate, post, prepost = bool(opt & 1), bool(opt & 2), bool(opt & 4)
            offset_instances = prepost or (post and sensor_rate)
            known = "INS_LOG_BAT_OPT" in first
            if not known: w.line("warn", "INS_LOG_BAT_OPT is not in the log: confirm whether the batch data is pre or post filter")
            if not num_gyro:
                known = known and not offset_instances
                w.line("warn", "INS_GYR_ID is not in the log: instance numbers are used as gyro numbers")
            elif not offset_instances and max(batches) >= num_gyro:
                w.line("warn", "pre and post instances without the matching INS_LOG_BAT_OPT: confirm the filter stage")
                offset_instances, known = True, False
            for inst, items in sorted(batches.items()):
                sensor, is_post = (inst - num_gyro, True) if offset_instances and num_gyro and inst >= num_gyro else (inst, post and not prepost)
                if not 0 <= sensor < 3: continue
                segs, off, out = [], 0, [array("h") for _ in range(3)]
                for sample_time, rate, scale, xyz in items:
                    for a in range(3): out[a].extend(xyz[a])
                    segs.append((sample_time, rate, off, len(xyz[0]), scale)); off += len(xyz[0])
                for axis, a in zip("xyz", out): w.blob(f"batch_{inst}.{axis}", a)
                emit("batch", inst, sensor, is_post, segs, max(item[1] for item in items), known)

    g = msgs.get
    w.timed("att", g("ATT", {}), roll="Roll", pitch="Pitch")
    w.timed("rate", g("RATE", {}), aout="AOut")
    w.timed("pos", g("POS", {}), alt="RelHomeAlt")
    w.timed("ctun", g("CTUN", {}), tho="ThO")
    w.timed("ftn1", g("FTN1", {}), v="PkAvg")
    for name in ("RCOU", "RCO2", "RCO3"):
        w.timed(name.lower(), g(name, {}), **{c: c for c in RC})
    for name, prefix, columns in (("RPM", "rpm", dict(v="RPM", h="H")), ("ESC", "esc", dict(v="RPM")),
                                  ("FTN2", "ftn2", dict(px="PkX", py="PkY", ex="EnX", ey="EnY")),
                                  ("BARO", "baro", dict(alt="Alt")), ("BAT", "bat", dict(volt="Volt", voltr="VoltR")),
                                  ("FTNS", "ftns", dict(nf="NF")),
                                  ("FTN", "ftn", dict(ndn="NDn", **{f"nf{i}": f"NF{i}" for i in range(1, 17)}))):
        msg = g(name)
        if not msg: continue
        col = _instance_column(msgs, log, name)
        if col in msg:
            for inst, ids in _by_instance(msg, col).items(): w.timed(f"{prefix}{inst}", msg, ids, **columns)
        elif name == "RPM":
            w.timed("rpm0", msg, v="rpm1"); w.timed("rpm1", msg, v="rpm2")
    tmp = index + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f: f.write("\n".join(w.lines) + "\n")
    os.replace(tmp, index)   # written last, so a cancelled extraction is never mistaken for a cache
    return out_dir
