"""Related parameters, per-flight profile and per-flight 3D paths on Google satellite images."""
import math
import urllib.request, urllib.parse, urllib.error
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
M=111195.0   # metres per degree of latitude
def flights(bundle):
    """One entry per take-off: path points (east, north, height, distance flown) and lettered key points."""
    p=path3d(bundle); t0=bundle.get("t0_s",0); out=[]
    for a,b in (bundle["report"].get("flight_summary") or {}).get("airborne_intervals_us",[]):
        q=[x for x in p if a/1e6-t0<=x[0]<=b/1e6-t0]
        if len(q)<2: continue
        d=[0.0]
        for u,v in zip(q,q[1:]): d.append(d[-1]+math.hypot(v[1]-u[1],v[2]-u[2]))
        pts=[(x[1],x[2],x[3],m) for x,m in zip(q,d)]
        near=lambda f:min(range(len(d)),key=lambda i:abs(d[i]-f*d[-1]))
        keys=[("A","Takeoff",0),("B","One third of path",near(1/3)),("H","Highest point",max(range(len(pts)),key=lambda i:pts[i][2])),("C","Two thirds of path",near(2/3)),("L","Landing",len(pts)-1)]
        out.append({"pts":pts,"keys":[(l,n,pts[i]) for l,n,i in keys]})
    return out
def world(lat,lon,z):
    n=256*2**z; s=math.sin(math.radians(lat))
    return (lon+180)/360*n,(0.5-math.log((1+s)/(1-s))/(4*math.pi))*n
def satellite(origin,flight,key,fetch=None):
    """Google Static Maps satellite image with the path drawn by Google. Height is drawn towards the top of the image.
    Returns (jpeg bytes, label positions as fractions from left/top). The image itself is not altered afterwards."""
    ll=lambda e,n:(origin[0]+n/M,origin[1]+e/(M*math.cos(math.radians(origin[0]))))
    pts=flight["pts"]; step=max(1,len(pts)//70); p=pts[::step]+[pts[-1]]
    ground=[ll(e,n) for e,n,_,_ in p]; high=[ll(e,n+h) for e,n,h,_ in p]; both=ground+high
    c=((min(a for a,_ in both)+max(a for a,_ in both))/2,(min(b for _,b in both)+max(b for _,b in both))/2)
    for z in range(20,0,-1):
        w=[world(a,b,z) for a,b in both]
        if max(x for x,_ in w)-min(x for x,_ in w)<=520 and max(y for _,y in w)-min(y for _,y in w)<=250: break
    txt=lambda v:"|".join(f"{a:.6f},{b:.6f}" for a,b in v)
    q=[("center",f"{c[0]:.6f},{c[1]:.6f}"),("zoom",z),("size","640x320"),("scale",2),("maptype","satellite"),("format","jpg"),
       ("path","color:0xffffffaa|weight:2|"+txt(ground))]
    q+=[("path","color:0xffffff88|weight:1|"+txt([ground[i],high[i]])) for i in range(0,len(p),max(1,len(p)//14))]
    q.append(("path","color:0xffff00ff|weight:4|"+txt(high)))
    lab=[]; cx,cy=world(*c,z)
    for letter,_,(e,n,h,_) in flight["keys"]:
        top=ll(e,n+h); color="green" if letter=="A" else "red" if letter=="L" else "yellow"
        q.append(("markers",f"color:{color}|label:{letter}|{top[0]:.6f},{top[1]:.6f}"))
        x,y=world(*top,z); lab.append(((x-cx+320)/640,(y-cy+160)/320,letter,h))
    url="https://maps.googleapis.com/maps/api/staticmap?"+urllib.parse.urlencode(q+[("key",key)])
    data=(fetch or (lambda u:urllib.request.urlopen(u,timeout=20).read()))(url)
    if data[:2]!=b"\xff\xd8": raise ValueError("Google did not return a map image")
    return data,lab
def map_error(e):   # never include the URL: it holds the API key
    if isinstance(e,urllib.error.HTTPError): return f"Google refused the request (HTTP {e.code}); check the API key and billing"
    if isinstance(e,urllib.error.URLError): return "no internet connection"
    return str(e) if isinstance(e,ValueError) else type(e).__name__
