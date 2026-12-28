import pathlib, struct, sys
import pytest
from uavlog.filterdata import extract, _split_raw
from uavlog.decoder import Cancelled
sys.path.insert(0, str(pathlib.Path(__file__).parent / "filter_parity"))
import synth

def index(tmp_path, data, name="a"):
    f = tmp_path / f"{name}.bin"; f.write_bytes(data)
    out = pathlib.Path(extract(str(f), str(tmp_path / name)))
    rows = [l.split("\t") for l in (out / "index.tsv").read_text().splitlines()]
    return out, rows, lambda kind: [r for r in rows if r[0] == kind]

def test_raw_segments_split_at_dropouts_and_files_match(tmp_path):
    out, _, kind = index(tmp_path, synth.raw_log({**synth.BASE, "INS_RAW_LOG_OPT": 9}, 2))
    assert [(r[2], r[3], r[4]) for r in kind("data")] == [("0", "0", "0"), ("1", "1", "0"), ("2", "0", "1"), ("3", "1", "1")]
    segs = [r for r in kind("seg") if r[2] == "0"]
    assert len(segs) == 3   # two deliberate dropouts
    assert (out / "raw_0.x").stat().st_size == 4 * sum(int(r[6]) for r in segs)
    assert all(abs(float(r[4]) - 2000) < 5 for r in segs)

def test_split_drops_short_runs_and_the_last_sample():
    t = [i * 1000 for i in range(200)] + [1_000_000 + i * 1000 for i in range(10)]
    (a, b, rate), = _split_raw(t)
    assert (a, b) == (0, 200) and rate == pytest.approx(1000 * 200 / 199)

def test_damaged_batch_is_dropped_and_the_rest_kept(tmp_path):
    log = synth.batch_log({**synth.BASE, "INS_GYR2_ID": 0, "INS_LOG_BAT_OPT": 4}, 2)
    head = synth.HEAD + bytes([synth.MSGS["ISBD"][0]])
    at = log.index(head, len(log) // 2); size = 3 + struct.calcsize("<QHH64s64s64s")
    _, _, whole = index(tmp_path, log, "whole")
    _, _, cut = index(tmp_path, log[:at] + log[at + size:], "cut")
    assert len(cut("seg")) == len(whole("seg")) - 1
    assert any("dropped" in r[1] for r in cut("warn"))

def test_log_without_gyro_data_has_parameters_and_no_datasets(tmp_path):
    log = synth.header(["ATT"]) + synth.params({"INS_GYRO_FILTER": 40}) + synth.rec("ATT", 1, 0.0, 0.0)
    _, _, kind = index(tmp_path, log)
    assert not kind("data") and kind("param")[0][1] == "INS_GYRO_FILTER"

def test_truncated_and_damaged_logs_are_reported(tmp_path):
    log = synth.raw_log({**synth.BASE, "INS_RAW_LOG_OPT": 1}, 2, seconds=1, gyros=1, prepost=False)
    _, _, kind = index(tmp_path, log[:len(log) // 2] + b"junk" + log[len(log) // 2:-5])
    text = " ".join(r[1] for r in kind("warn"))
    assert "damaged" in text and "truncated" in text and kind("data")

def test_empty_file_and_cache_reuse(tmp_path):
    out, _, kind = index(tmp_path, b"")
    assert not kind("data")
    before = (out / "index.tsv").stat().st_mtime_ns
    extract(str(tmp_path / "a.bin"), str(out))
    assert (out / "index.tsv").stat().st_mtime_ns == before

def test_cancelled_extraction_leaves_no_cache(tmp_path):
    f = tmp_path / "a.bin"; f.write_bytes(synth.raw_log({**synth.BASE}, 2))
    class Listener:
        def progress(self, x): pass
        def cancelled(self): return True
    with pytest.raises(Cancelled): extract(str(f), str(tmp_path / "c"), Listener())
    assert not (tmp_path / "c" / "index.tsv").exists()

def stages(kind):
    return [(r[2], r[3], r[4], r[6]) for r in kind("data")]   # instance, gyro, post, known

def test_stage_is_unknown_without_the_logging_option(tmp_path):
    p = {k: v for k, v in synth.BASE.items()}
    _, _, kind = index(tmp_path, synth.raw_log(p, 2, seconds=1, prepost=False))
    assert [s[3] for s in stages(kind)] == ["0", "0"]

def test_missing_gyro_ids_never_label_data_as_filtered(tmp_path):
    p = {"INS_RAW_LOG_OPT": 9}
    _, _, kind = index(tmp_path, synth.raw_log(p, 2, seconds=1, prepost=False))
    assert stages(kind) == [("0", "0", "0", "0"), ("1", "1", "0", "0")]
    assert any("INS_GYR_ID" in r[1] for r in kind("warn"))

def test_complete_logs_have_a_known_stage(tmp_path):
    _, _, kind = index(tmp_path, synth.raw_log({**synth.BASE, "INS_RAW_LOG_OPT": 9}, 2, seconds=1))
    assert {s[3] for s in stages(kind)} == {"1"}

def test_parameter_changes_are_recorded(tmp_path):
    log = synth.header(["ATT"]) + synth.params({"INS_GYRO_FILTER": 40}) + synth.params({"INS_GYRO_FILTER": 80, "ATC_X": 1})
    _, _, kind = index(tmp_path, log)
    assert [r[1:4] for r in kind("change")] == [["INS_GYRO_FILTER", "40.0", "80.0"]]

def test_invalid_gyro_samples_are_reported(tmp_path):
    log = synth.raw_log({**synth.BASE, "INS_RAW_LOG_OPT": 1}, 2, seconds=1, gyros=1, prepost=False)
    log += synth.rec("GYR", 101_500_000, 0, 101_500_000, float("nan"), 0.0, 0.0)
    log += synth.rec("GYR", 101_500_500, 0, 101_500_500, 0.0, 0.0, 0.0)
    _, _, kind = index(tmp_path, log)
    assert any("invalid samples" in r[1] for r in kind("warn"))
