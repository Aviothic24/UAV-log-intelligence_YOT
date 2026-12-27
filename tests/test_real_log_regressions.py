"""Synthetic reproductions of defects found with a real ArduCopter 4.6.3 dodecacopter log."""
import json
from uavlog import analyze
from uavlog.app_api import build
from test_diag import DEFS, mk, rw, F, M, U

HEAD=DEFS+rw(1,"QZ",U(0),b"ArduCopter V4.6.3")
ARM=rw(3,"QB",U(0),1)
def parm(k,v): return rw(2,"QNf",U(0),k.encode(),v)

def test_parameters_written_after_data_are_used():
    d=HEAD+ARM+b"".join(rw(8,"QBff",U(k/10),0,20.0,5) for k in range(50))+parm("BATT_LOW_VOLT",21)
    assert F(analyze(d),"BAT-VOLT")

def test_log_that_begins_armed_is_analysed():
    d=HEAD+b"".join(rw(4,"QBfffI",U(k/10),0,70,8,8,0) for k in range(50))+rw(3,"QB",U(6),0)
    r=analyze(d); f=F(r,"IMU-VIB")
    assert f and f[0]["phase"]=="armed" and r["armed_intervals_us"]==[[U(0),U(6)]]

def test_second_battery_and_unmeasured_current():
    d=HEAD+ARM+parm("BATT2_LOW_VOLT",21)+b"".join(rw(8,"QBff",U(k/10),0,24,0)+rw(8,"QBff",U(k/10),1,20,40) for k in range(50))
    r=analyze(d); m=M(r,"battery.power")["measurements"]
    assert m["instances"]["0"]["max_current"] is None and m["max_current"]==40 and m["instance"]==1
    assert [f["title"] for f in F(r,"BAT-VOLT")]==["Battery 2 voltage below configured low threshold"]

def test_instances_are_separate_graph_series(tmp_path):
    p=tmp_path/"a.bin"; p.write_bytes(HEAD+b"".join(rw(4,"QBfffI",U(k/10),i,i,i,i,0) for k in range(20) for i in range(3)))
    b=json.loads(build(str(p)))
    assert {"VIBE.VibeX","VIBE.VibeX #1","VIBE.VibeX #2"}<={s["name"] for s in b["channels"]["Vibration"]}
    assert not b["report"]["quality"]["backward_timestamps"]
