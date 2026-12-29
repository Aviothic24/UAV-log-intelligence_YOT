"""SYNTHETIC logs: they test rule logic, not real-world accuracy."""
import math
from uavlog import analyze
from test_diag import gen, F, mk, rw, DEFS, U
def with_params(base,**p): return base+b"".join(rw(2,"QNf",U(59),k.encode(),v) for k,v in p.items())
def test_setup_checks_only_on_recorded_values():
    assert F(analyze(gen()),"SET-")==[]                                       # missing parameters are never treated as zero
    r=analyze(with_params(gen(),BATT_FS_LOW_ACT=0,BATT_FS_CRT_ACT=1,EK3_SRC1_POSZ=3))
    assert [a["name"] for a in F(r,"SET-BATTFS")[0]["parameter_advice"]]==["BATT_FS_LOW_ACT"]
    assert F(r,"SET-HGTSRC") and any(x["title"].startswith("BATT_FS_LOW_ACT: now 0, suggested 2") for x in r["recommendations"])
def test_attitude_excursion():
    r=analyze(gen(att=lambda t:(8,0) if 20<t<22 or 30<t<32 else (0,0)))
    f=F(r,"OVR-Roll"); assert len(f)==1 and f[0]["measured"]["value"]==8.0 and f[0]["severity"]=="high"
    assert F(analyze(gen(att=lambda t:(3,0))),"OVR-")==[]
def test_rate_tracking_and_steady_demand():
    loose=lambda t:(10,0,0, 10*math.sin(t),10*math.sin(t),0, 0,0,-0.03, 0,0,0)
    r=analyze(gen(rate=loose)); assert F(r,"RTRK-Roll") and not F(r,"RTRK-Pitch")
    m=F(r,"MIX-YAW"); assert m and m[0]["measured"]["value"]==-3.0 and not F(r,"MIX-ROLL")
def test_altitude_not_judged_in_stabilize():
    bad=lambda t:(10.,6.)
    assert F(analyze(gen(alt=bad)),"ALT-TRK")
    head=mk(20,"MODE","QB","TimeUS,ModeNum")
    d=gen(alt=bad); i=d.index(rw(1,"QZ",U(0),b"ArduCopter V4.5.7"))
    assert F(analyze(d[:i]+head+rw(20,"QB",U(0),0)+d[i:]),"ALT-TRK")==[]
def test_drift_offset_recovered():
    defs=mk(21,"XKF1","QBff","TimeUS,C,VN,VE"); body=b""; vn=0.0; dt=0.1
    for k in range(400):
        t=5+k*dt; us=U(t); pitch=2*math.sin(k/15)
        vn+=(-9.80665*math.radians(pitch+1.5)-0.1*vn)*dt           # zero acceleration needs pitch -1.5 deg
        body+=rw(5,"Qffffff",us,0,0,pitch,pitch,0,0)+rw(21,"QBff",us,0,vn,0.0)
    r=analyze(DEFS+defs+rw(1,"QZ",U(0),b"ArduCopter V4.5.7")+rw(3,"QB",U(1),1)+body)
    f=F(r,"DRIFT-LEVEL"); assert f and abs(f[0]["measured"]["value"]+1.5)<0.2
