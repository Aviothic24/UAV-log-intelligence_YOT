"""SYNTHETIC logs for compass, power, scheduler and flight summary."""
from uavlog import analyze
from test_diag import DEFS, mk, rw, F, M, U
HEAD=DEFS+rw(1,"QZ",U(0),b"ArduCopter V4.6.3")+rw(3,"QB",U(0),1)
def mags(extra=b""):
    return analyze(HEAD+extra+b"".join(rw(11,"QBfff",U(k/10),i,*v) for k in range(50) for i,v in enumerate(((300,0,0),(900,0,0)))))
def test_disabled_compass_is_not_flagged():
    assert [f["title"][-11:] for f in F(mags(),"MAG-FIELD")]==["(compass 2)"]
    r=mags(rw(2,"QNf",U(0),b"COMPASS_USE2",0))
    assert F(r,"MAG-")==[] and M(r,"compass.field")["measurements"]["instance1"]["used_for_navigation"] is False
def test_board_voltage():
    d=lambda v:HEAD+mk(20,"POWR","Qf","TimeUS,Vcc")+b"".join(rw(20,"Qf",U(k/10),v) for k in range(20))
    assert F(analyze(d(4.4)),"PWR-VCC") and not F(analyze(d(5.1)),"PWR-")
def test_airborne_distance_speed():
    d=(HEAD+mk(21,"EV","QB","TimeUS,Id")+mk(22,"GPS","QBBffff","TimeUS,I,Status,Lat,Lng,Spd,HDop")
       +rw(21,"QB",U(1),28)+rw(22,"QBBffff",U(2),0,3,0,0,4,1)+rw(22,"QBBffff",U(3),0,3,0.001,0,5,1)+rw(21,"QB",U(11),18))
    f=analyze(d)["flight_summary"]
    assert f["airborne_s"]==10 and 110<f["distance_m"]<113 and f["max_ground_speed_m_s"]==5
def test_no_land_detector_means_unavailable():
    assert analyze(HEAD)["flight_summary"]["airborne_s"] is None
def test_tracking_error_on_ground_is_ignored_but_airborne_is_flagged():
    def log(a,b): 
        ev=mk(21,"EV","QB","TimeUS,Id")
        rows=[rw(5,"Qffffff",U(k/10),30,0,0,0,0,0) for k in range(100)]
        return HEAD+ev+rw(21,"QB",U(a[0]),a[1])+b"".join(rows[:50])+rw(21,"QB",U(5),b)+b"".join(rows[50:])
    assert F(analyze(log((0,18),28)),"ATT-TRK")[0]["start_us"]>=U(5)
    assert F(analyze(log((0,28),18)),"ATT-TRK")[0]["end_us"]<U(5)
