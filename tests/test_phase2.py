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
def test_report_uses_log_name_and_links_docs(tmp_path):
    import io, json, pypdf
    from uavlog.app_api import build
    from uavlog.report import from_bundle_file
    (tmp_path/"log.bin").write_bytes(HEAD+b"".join(rw(4,"QBfffI",U(k/10),0,70,8,8,0) for k in range(50)))
    (tmp_path/"result.json").write_text(build(str(tmp_path/"log.bin"))); (tmp_path/"meta.txt").write_text("00000045.BIN\n")
    from_bundle_file(str(tmp_path/"result.json"),str(tmp_path/"r.pdf"))
    t=" ".join(p.extract_text() for p in pypdf.PdfReader(str(tmp_path/"r.pdf")).pages)
    assert "00000045.BIN" in t and "common-measuring-vibration" in t
def test_docx_and_pdf_from_real_sample(tmp_path):
    import zipfile, xml.dom.minidom, pypdf
    from uavlog.app_api import build
    from uavlog.report import from_bundle_file
    (tmp_path/"result.json").write_text(build("testdata/test.BIN"))
    d=from_bundle_file(str(tmp_path/"result.json"),str(tmp_path/"r.docx"))
    z=zipfile.ZipFile(d)
    for n in z.namelist():
        if not n.endswith(".png"): xml.dom.minidom.parseString(z.read(n))
    assert any("charts/" in n for n in z.namelist())
    assert pypdf.PdfReader(from_bundle_file(str(tmp_path/"result.json"),str(tmp_path/"r.pdf"))).pages
def test_log_multiplier_applied_once():
    from uavlog.app_api import scale
    d={"PM":{"fields":["Load"],"format":"H","multipliers":{"Load":0.1}},"ATT":{"fields":["Roll"],"format":"c","multipliers":{"Roll":0.01}}}
    assert list(scale(d,"PM.Load",[353]))==[35.3] and scale(d,"ATT.Roll #1",[2.5])==[2.5]
def test_related_params_only_recorded():
    from uavlog.extras import related
    assert related("ATT-TRK-Yaw",{"ATC_ANG_YAW_P":4.5})=="ATC_ANG_YAW_P = 4.5" and related("ATT-TRK-Yaw",{})==""
def test_satellite_map_per_flight_and_key_never_printed(tmp_path):
    import io, zipfile, pypdf, urllib.error
    from PIL import Image
    from uavlog.brief import make
    from uavlog.docx import Docx
    j=io.BytesIO(); Image.new("RGB",(1280,640),(40,90,40)).save(j,"JPEG"); urls=[]
    def fetch(u): urls.append(u); return j.getvalue()
    b={"report":analyze(HEAD),"t0_s":0,"origin":[10,76],"path":[[1,0,0],[2,10,5],[11,20,0],[12,25,5]],
       "channels":{"Altitude":[{"name":"CTUN.Alt","t":[1,2,11,12],"v":[0,8,0,6],"min":0,"max":8,"mean":3,"unit":"m"}]}}
    b["report"]["flight_summary"]={"airborne_intervals_us":[[1000000,2000000],[11000000,12000000]]}
    pdf=make(b,"2026-01-01",map_key="SECRET",fetch=fetch); text=" ".join(p.extract_text() for p in pypdf.PdfReader(io.BytesIO(pdf)).pages)
    assert len(urls)==2 and "maptype=satellite" in urls[0] and b"DCTDecode" in pdf and "Flight 2: 3D flight path" in text and "H 8.0 m" in text and "SECRET" not in text
    assert "word/media/map1.jpg" in zipfile.ZipFile(io.BytesIO(make(b,"x",Docx,"SECRET",fetch))).namelist()
    def bad(u): raise urllib.error.URLError(u)
    t=" ".join(p.extract_text() for p in pypdf.PdfReader(io.BytesIO(make(b,"x",map_key="SECRET",fetch=bad))).pages)
    assert "no internet connection" in t and "SECRET" not in t
