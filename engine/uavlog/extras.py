"""Related parameters, per-flight profile, 3D path projection and Google Earth (KML) export."""
import math
from xml.sax.saxutils import escape
PARAMS={"ATT-TRK-Yaw":("ATC_ANG_YAW_P","ATC_RAT_YAW_P","ATC_RAT_YAW_I","ATC_ACCEL_Y_MAX","MOT_YAW_HEADROOM"),
 "ATT-TRK-Roll":("ATC_ANG_RLL_P","ATC_RAT_RLL_P","ATC_RAT_RLL_D","ATC_ACCEL_R_MAX"),"ATT-TRK-Pitch":("ATC_ANG_PIT_P","ATC_RAT_PIT_P","ATC_RAT_PIT_D","ATC_ACCEL_P_MAX"),
 "OSC-":("ATC_RAT_RLL_P","ATC_RAT_RLL_D","ATC_RAT_PIT_P","ATC_RAT_PIT_D","INS_GYRO_FILTER"),"ERR-5":("FS_THR_ENABLE","FS_THR_VALUE","RC_FS_TIMEOUT"),
 "ERR-2":("RC_PROTOCOLS","RC_FS_TIMEOUT","FS_THR_ENABLE"),"IMU-":("INS_ACCEL_FILTER","INS_HNTCH_ENABLE","INS_HNTCH_MODE"),"GPS-":("GPS1_TYPE","GPS_HDOP_GOOD","EK3_SRC1_POSXY"),
 "BAT-":("BATT_LOW_VOLT","BATT_CRT_VOLT","BATT2_LOW_VOLT","BATT2_CRT_VOLT","BATT_FS_LOW_ACT"),"MAG-":("COMPASS_USE","COMPASS_ORIENT","COMPASS_MOTCT"),
 "EKF-":("FS_EKF_THRESH","FS_EKF_ACTION"),"MOT-":("MOT_THST_EXPO","MOT_SPIN_MIN","MOT_PWM_MIN","MOT_PWM_MAX"),"ALT-":("PSC_ACCZ_P","PSC_ACCZ_I","MOT_THST_HOVER"),
 "PM-":("SCHED_LOOP_RATE",),"PWR-":("BRD_VBUS_MIN",)}
PAGE="https://ardupilot.org/copter/docs/parameters.html"
def related(rule,values):
    """Only parameters actually recorded in this log, with their recorded values. No new value is proposed."""
    names=next((v for k,v in PARAMS.items() if rule.startswith(k)),())
    return ", ".join(f"{n} = {values[n]:.4g}" for n in names if values.get(n) is not None)
def at(s,t,tol=5):
    if not s or not s["t"]: return None
    i=min(range(len(s["t"])),key=lambda k:abs(s["t"][k]-t))
    return s["v"][i] if abs(s["t"][i]-t)<=tol else None
def series(bundle,name):
    return next((s for l in bundle.get("channels",{}).values() for s in l if s["name"]==name),None)
def profile(bundle):
    """One column per flight: (label, values) rows."""
    r=bundle["report"]; t0=bundle.get("t0_s",0); rel=lambda us:us/1e6-t0; path=bundle.get("path") or []
    fl=r.get("flight_summary") or {}; arms=r.get("armed_intervals_us") or []; pv=r["parameters"]["values"]
    bat=next((b for b in(series(bundle,"BAT.Volt #1"),series(bundle,"BAT.Volt")) if b),None); alt=series(bundle,"CTUN.Alt")
    clock=lambda s:f"{int(max(s,0)//60):02d}:{int(max(s,0)%60):02d}"; v=lambda x:"Not logged" if x is None else f"{x:.2f} V"
    cols=[]
    for a,b in fl.get("airborne_intervals_us",[]):
        ta,tb=rel(a),rel(b); arm=next(((rel(x),rel(y)) for x,y in arms if x<=a<=y),None)
        inside=[x for t,x in zip(bat["t"],bat["v"]) if ta<=t<=tb] if bat else []
        heights=[x for t,x in zip(alt["t"],alt["v"]) if ta<=t<=tb] if alt else []
        pts=[p for p in path if ta<=p[0]<=tb]
        dist=sum(math.hypot(q[1]-p[1],q[2]-p[2]) for p,q in zip(pts,pts[1:])) if len(pts)>1 else None
        modes=[str(m["name"]) for m in r["modes"] if a<=m["time_us"]<=b]
        sticks=[]
        for i,n in enumerate(("Roll","Pitch","Throttle","Yaw"),1):
            ch=series(bundle,f"RCIN.C{int(pv.get('RCMAP_'+n.upper(),i))}"); trim=pv.get(f"RC{int(pv.get('RCMAP_'+n.upper(),i))}_TRIM",1500)
            if n=="Throttle": trim=1500
            if ch and any(abs(x-trim)>50 for t,x in zip(ch["t"],ch["v"]) if ta<=t<=tb): sticks.append(n)
        cols.append({"Battery at arming":v(at(bat,max(arm[0],bat["t"][0]) if bat else 0)) if arm else "Not logged",
          "Battery in flight":f"{max(inside):.2f} to {min(inside):.2f} V" if inside else "Not logged","Battery at landing":v(at(bat,tb)),
          "Battery after disarm":v(at(bat,arm[1]+2)) if arm else "Not logged","Takeoff time":clock(ta),
          "Highest altitude":f"{max(heights):.1f} m" if heights else "Not logged","Distance covered":f"{dist:.0f} m" if dist is not None else "Not logged",
          "Return":"RTL mode used" if any("RTL" in m for m in modes) else (f"RTL not used; landed {math.hypot(pts[-1][1]-pts[0][1],pts[-1][2]-pts[0][2]):.0f} m from takeoff" if pts else "RTL not used"),
          "Pilot input":(", ".join(sticks)+" sticks used") if sticks else "No stick movement recorded","Landing time":clock(tb),"Time in the air":f"{int((tb-ta)//60)} min {int((tb-ta)%60)} s"})
    return cols
def path3d(bundle):
    """[(t, east, north, height above home)] using the logged CTUN altitude."""
    alt=series(bundle,"CTUN.Alt")
    return [(t,e,n,max(at(alt,t) or 0,0)) for t,e,n in bundle.get("path") or []] if alt else []
def view(bundle):
    """Oblique projection. Returns named polylines [(name,x,y)] and height scale factor."""
    p=path3d(bundle)
    if len(p)<2: return [],1
    span=max(max(q[1] for q in p)-min(q[1] for q in p),max(q[2] for q in p)-min(q[2] for q in p),1)
    k=max(1,round(0.5*span/max(max(q[3] for q in p),1),1))
    pr=lambda e,n,h:(e+0.5*n,0.45*n+h*k)
    line=lambda name,pts:(name,[x for x,_ in pts],[y for _,y in pts])
    out=[line("Flight path (3D)",[pr(e,n,h) for _,e,n,h in p]),line("Shadow on ground",[pr(e,n,0) for _,e,n,_ in p])]
    step=max(1,len(p)//14)
    drops=[]
    for _,e,n,h in p[::step]: drops+= [pr(e,n,0),pr(e,n,h),pr(e,n,0)]
    out.append(line("Height lines",drops))
    r=bundle["report"]; t0=bundle.get("t0_s",0)
    for i,(a,b) in enumerate((r.get("flight_summary") or {}).get("airborne_intervals_us",[])):
        for lab,us in(("Takeoff",a),("Landing",b)):
            q=min(p,key=lambda q:abs(q[0]-(us/1e6-t0))); out.append(line(f"{lab} {i+1}",[pr(q[1],q[2],q[3])]))
    return out,k
def kml(bundle):
    o=bundle.get("origin"); p=path3d(bundle)
    if not o or len(p)<2: raise ValueError("No GPS path to export")
    c=lambda e,n,h:f"{o[1]+e/(111195.0*math.cos(math.radians(o[0]))):.7f},{o[0]+n/111195.0:.7f},{h:.1f}"
    marks=""; t0=bundle.get("t0_s",0)
    for i,(a,b) in enumerate((bundle["report"].get("flight_summary") or {}).get("airborne_intervals_us",[])):
        for lab,us in(("Takeoff",a),("Landing",b)):
            q=min(p,key=lambda q:abs(q[0]-(us/1e6-t0))); marks+=f"<Placemark><name>{lab} {i+1}</name><Point><altitudeMode>relativeToGround</altitudeMode><coordinates>{c(*q[1:])}</coordinates></Point></Placemark>"
    coords=" ".join(c(*q[1:]) for q in p)
    return ('<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2"><Document>'
      f'<name>{escape(bundle.get("filename") or "Flight path")}</name><Style id="p"><LineStyle><color>ff00ffff</color><width>3</width></LineStyle><PolyStyle><color>5500ffff</color></PolyStyle></Style>'
      f'<Placemark><name>Flight path</name><styleUrl>#p</styleUrl><LineString><extrude>1</extrude><altitudeMode>relativeToGround</altitudeMode><coordinates>{coords}</coordinates></LineString></Placemark>{marks}</Document></kml>')
