"""Deterministic synthetic DataFlash logs for Filter Review tests. Not flight data."""
import math, random, struct, sys, pathlib

HEAD = b"\xa3\x95"
CODE = {"b": "b", "B": "B", "h": "h", "H": "H", "i": "i", "I": "I", "f": "f", "d": "d", "n": "4s", "N": "16s",
        "Z": "64s", "Q": "Q", "a": "64s"}
MSGS = {  # name: (type id, format, columns, instance column or None)
    "UNIT": (10, "QbZ", "TimeUS,Id,Label", None), "MULT": (11, "Qbd", "TimeUS,Id,Mult", None),
    "FMTU": (12, "QBNN", "TimeUS,FmtType,UnitIds,MultIds", None), "PARM": (13, "QNff", "TimeUS,Name,Value,Default", None),
    "VER": (14, "QBHBBBBIZHBB", "TimeUS,BT,BST,Maj,Min,Pat,FWT,GH,FWS,APJ,BU,FV", None),
    "VERO": (15, "QBHBBBBIZHB", "TimeUS,BT,BST,Maj,Min,Pat,FWT,GH,FWS,APJ,BU", None),
    "MSG": (16, "QZ", "TimeUS,Message", None), "GYR": (20, "QBQfff", "TimeUS,I,SampleUS,GyrX,GyrY,GyrZ", "I"),
    "ISBH": (21, "QHBBHHQf", "TimeUS,N,type,instance,mul,smp_cnt,SampleUS,smp_rate", None),
    "ISBD": (22, "QHHaaa", "TimeUS,N,seqno,x,y,z", None), "IMU": (23, "QBH", "TimeUS,I,GHz", "I"),
    "ATT": (30, "Qff", "TimeUS,Roll,Pitch", None), "RATE": (31, "Qf", "TimeUS,AOut", None),
    "POS": (32, "Qf", "TimeUS,RelHomeAlt", None), "RPM": (33, "QBfB", "TimeUS,I,RPM,H", "I"),
    "ESC": (34, "QBf", "TimeUS,Instance,RPM", "Instance"), "FTN1": (35, "Qf", "TimeUS,PkAvg", None),
    "FTN2": (36, "QBffff", "TimeUS,I,PkX,PkY,EnX,EnY", "I"),
    "RCOU": (37, "Q" + "H" * 14, "TimeUS," + ",".join(f"C{i}" for i in range(1, 15)), None),
    "BARO": (38, "QBf", "TimeUS,I,Alt", "I"), "BAT": (39, "QBff", "TimeUS,Inst,Volt,VoltR", "Inst"),
    "FTNS": (40, "QBf", "TimeUS,I,NF", "I"), "FTN": (41, "QBBff", "TimeUS,I,NDn,NF1,NF2", "I"),
}

def rec(name, *v):
    t, fmt, _, _ = MSGS[name]
    out = [x.encode() if isinstance(x, str) else x for x in v]
    return HEAD + bytes([t]) + struct.pack("<" + "".join(CODE[c] for c in fmt), *out)

def header(names):
    b = b""
    for n in ["UNIT", "MULT", "FMTU", "PARM"] + [x for x in names if x not in ("UNIT", "MULT", "FMTU", "PARM")]:
        t, fmt, cols, _ = MSGS[n]
        label = "VER" if n == "VERO" else n
        length = 3 + struct.calcsize("<" + "".join(CODE[c] for c in fmt))
        b += HEAD + bytes([128]) + struct.pack("<BB4s16s64s", t, length, label.encode(), fmt.encode(), cols.encode())
    b += rec("UNIT", 0, ord("-"), "") + rec("UNIT", 0, ord("#"), "instance") + rec("MULT", 0, ord("-"), 0.0)
    for n in names:
        t, fmt, cols, inst = MSGS[n]
        if inst:
            units = "".join("#" if c == inst else "-" for c in cols.split(","))
            b += rec("FMTU", 0, t, units, "-" * len(fmt))
    return b

def params(p):
    return b"".join(rec("PARM", 1000, k, float(v), 0.0) for k, v in p.items())

def notch(prefix, mode, freq, bw, att, ref, harmonics, opts, fm=1.0, mask=0):
    return {prefix + k: v for k, v in dict(ENABLE=1, MODE=mode, FREQ=freq, BW=bw, ATT=att, REF=ref,
                                           FM_RAT=fm, HMNCS=harmonics, OPTS=opts, ESCMSK=mask).items()}

def motor_hz(t):
    return 90 + 25 * math.sin(2 * math.pi * t / 5.0)

def gyro(t, f_phase, post, rng):
    g = 0.15 if post else 1.0
    s = lambda a, h: a * g * math.sin(h * f_phase) + 0.01 * rng.gauss(0, 1)
    return (s(0.4, 1) + s(0.15, 2), s(0.3, 1) + 0.05 * math.sin(2 * math.pi * 300 * t), s(0.1, 3))

def ver(fv):
    base = (500, 10, 0, 4, 6, 0, 255, 0x1234, "ArduCopter V4.6.0 (synthetic)", 0, 2)
    return ("VER", rec("VER", *base, fv)) if fv else ("VERO", rec("VERO", *base))

def context(t0, seconds, rng):
    """Flight data and every notch tracking source, shared by the raw and batch scenarios."""
    b = b""
    for k in range(int(seconds * 20)):
        t = k / 20.0; us = int((t0 + t) * 1e6); f = motor_hz(t)
        thr = 0.0 if t < 0.5 or t > seconds - 0.5 else 0.2 * (f / 90.0) ** 2
        b += rec("ATT", us, 2 * math.sin(t), math.cos(t)) + rec("RATE", us, thr) + rec("POS", us, t)
        b += rec("RPM", us, 0, f * 60, 0 if 3.0 < t < 3.3 else 1) + rec("RPM", us, 1, f * 60 * 1.1, 1)
        for i in range(4):
            b += rec("ESC", us + i * 100, i, f * 60 * (1 + 0.02 * i))
            b += rec("FTN2", us, i % 3, f + i, f - i, 2.0 + i, 1.0) if i < 3 else b""
        b += rec("FTN1", us, f) + rec("FTNS", us, 0, f) + rec("FTN", us, 1, 2, f, 2 * f)
        b += rec("RCOU", us, *[int(1150 + 600 * min(thr * (1 + 0.05 * i), 1)) for i in range(14)])
        b += rec("BARO", us, 0, 100 + 3 * t) + rec("BAT", us, 0, 46.0 - 0.2 * t, 47.0 - 0.2 * t)
    return b

TRACK = ["ATT", "RATE", "POS", "RPM", "ESC", "FTN1", "FTN2", "RCOU", "BARO", "BAT", "FTNS", "FTN"]
MOTORS = {"FRAME_CLASS": 1, "SERVO1_FUNCTION": 33, "SERVO2_FUNCTION": 34, "SERVO3_FUNCTION": 35,
          "SERVO4_FUNCTION": 36, "MOT_THST_EXPO": 0.65, "MOT_SPIN_MAX": 0.95, "MOT_SPIN_MIN": 0.15,
          "MOT_PWM_MIN": 1000, "MOT_PWM_MAX": 2000, "MOT_BAT_VOLT_MIN": 39.6, "MOT_BAT_VOLT_MAX": 50.4,
          "MOT_BAT_IDX": 0, "MOT_OPTIONS": 0, "BARO_PRIMARY": 0}
BASE = {"INS_GYR_ID": 3604746, "INS_GYR2_ID": 3997970, "INS_GYRO_FILTER": 40, "SCHED_LOOP_RATE": 400,
        "AHRS_EKF_TYPE": 3, "EK3_PRIMARY": 0, **MOTORS}

def raw_log(p, fv, seconds=8.0, rate=2000.0, gyros=2, prepost=True, seed=1, dropouts=True, t0=100.0):
    rng = random.Random(seed); vn, vrec = ver(fv)
    out = header([vn, "MSG", "GYR", "IMU"] + TRACK) + params(p) + vrec + context(t0, seconds, rng)
    for i in range(gyros):
        out += rec("IMU", int(t0 * 1e6), i, int(rate))
    phase = 0.0; recs = []
    for k in range(int(seconds * rate)):
        t = k / rate; phase += 2 * math.pi * motor_hz(t) / rate
        if dropouts and (2.0 < t < 2.2 or 5.0 < t < 5.006):
            continue
        us = int((t0 + t) * 1e6) + rng.randint(-3, 3)
        for i in range(gyros):
            recs.append(rec("GYR", us, i, us, *gyro(t, phase, False, rng)))
            if prepost:
                recs.append(rec("GYR", us, i + 2, us, *gyro(t, phase, True, rng)))
    return out + b"".join(recs)

def batch_log(p, fv, seconds=8.0, rate=1000.0, seed=2, t0=100.0):
    rng = random.Random(seed); vn, vrec = ver(fv)
    out = header([vn, "MSG", "ISBH", "ISBD", "IMU"] + TRACK) + params(p) + vrec + context(t0, seconds, rng)
    out += rec("IMU", int(t0 * 1e6), 0, int(rate))
    n = 0; t = 0.0
    while t < seconds - 1.1:
        for inst in (0, 1):  # gyro 0 pre, then post (instance offset = number of gyros)
            us = int((t0 + t + inst * 0.001) * 1e6)
            out += rec("ISBH", us, n, 1, inst, 1000, 1024, us, rate)
            data = [gyro(t + k / rate, 2 * math.pi * motor_hz(t) * k / rate, inst == 1, rng) for k in range(1024)]
            for j in range(32):
                chunk = [struct.pack("<32h", *[int(round(data[j * 32 + k][a] * 1000)) for k in range(32)]) for a in range(3)]
                out += rec("ISBD", us, n, j, *chunk)
            n += 1
        t += 1.1
    return out

def scenarios():
    """name -> (log bytes, settings read by both the official tool harness and the Kotlin tests)."""
    s = {}
    p = {**BASE, "INS_RAW_LOG_OPT": 9, **notch("INS_HNTCH_", 1, 80, 40, 40, 0.2, 3, 1, 0.7),
         **notch("INS_HNTC2_", 0, 300, 30, 30, 0, 1, 0)}
    log = raw_log(p, 2)
    s["raw_throttle_v2"] = (log, {"window": 256})
    s["raw_alias_psd"] = (log, {"window": 512, "alias": "on", "start": 101, "end": 106})
    p = {**BASE, "INS_GYR2_ID": 0, "INS_LOG_BAT_OPT": 4, **notch("INS_HNTCH_", 2, 70, 30, 35, 1.0, 7, 16, 0.8)}
    s["batch_rpm_v1"] = (batch_log(p, 0), {"perBatch": 3, "alias": "only"})
    p = {**BASE, "INS_RAW_LOG_OPT": 9, **notch("INS_HNTCH_", 3, 80, 40, 40, 1.0, 3, 66, 1.0, 11),
         **notch("INS_HNTC2_", 4, 80, 40, 30, 1.0, 1, 2), **notch("INS_HNTC3_", 5, 90, 20, 20, 1.0, 1, 0),
         **notch("INS_HNTC4_", 3, 100, 30, 25, 1.0, 5, 32, 0.9, 5)}
    s["raw_multi_v4"] = (raw_log(p, 4, seed=3), {"window": 256})
    p = {**BASE, "INS_RAW_LOG_OPT": 1, **notch("INS_HNTCH_", 1, 85, 40, 40, 0.18, 3, 2, 1.0),
         **notch("INS_HNTC2_", 4, 85, 40, 30, 1.0, 1, 0)}
    s["raw_motors_v3"] = (raw_log(p, 3, gyros=1, prepost=False, rate=1000.0, seed=4), {"window": 256})
    return s

def write(out_dir):
    out = pathlib.Path(out_dir)
    for name, (log, cfg) in scenarios().items():
        d = out / name; d.mkdir(parents=True, exist_ok=True)
        (d / "log.bin").write_bytes(log)
        (d / "config.tsv").write_text("".join(f"{k}\t{v}\n" for k, v in cfg.items()))

if __name__ == "__main__":
    write(sys.argv[1])
