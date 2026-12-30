"""Single-pass data bundle for the Android UI; unit and field availability come from the log itself."""
import json, math
from array import array
from .analysis import analyze_file
PIDF=("Tar","Act","Des","Err","P","I","D","FF","AFF","Dmod")
GROUPS={"Roll":[("ATT","DesRoll"),("ATT","Roll")],"Pitch":[("ATT","DesPitch"),("ATT","Pitch")],
 "Yaw":[("ATT","DesYaw"),("ATT","Yaw")],
 "Roll rate":[("RATE","RDes"),("RATE","R")],"Pitch rate":[("RATE","PDes"),("RATE","P")],"Yaw rate":[("RATE","YDes"),("RATE","Y")],
 "Rate tracking error":[],"Rate controller output":[("RATE","ROut"),("RATE","POut"),("RATE","YOut")],
 "PID roll":[("PIDR",f) for f in PIDF],"PID pitch":[("PIDP",f) for f in PIDF],"PID yaw":[("PIDY",f) for f in PIDF],
 "Altitude":[("CTUN","DAlt"),("CTUN","Alt"),("BARO","Alt")],
 "Climb rate":[("CTUN","DCRt"),("CTUN","CRt"),("BARO","CRt")],"GPS speed":[("GPS","Spd")],
 "GPS satellites":[("GPS","NSats")],"GPS HDop":[("GPS","HDop")],
 "Battery voltage":[("BAT","Volt"),("CURR","Volt")],"Current":[("BAT","Curr"),("CURR","Curr")],
 "RC input":[("RCIN",f"C{i}") for i in range(1,9)],"Throttle":[("CTUN","ThI"),("CTUN","ThO")],
 "Velocity":[("XKF1",f) for f in("VN","VE","VD")],"Consumed capacity":[("BAT","CurrTot")],"Clipping":[("VIBE",f) for f in("Clip","Clip0","Clip1","Clip2")],
 "GPS altitude":[("GPS","Alt")],"EKF position":[("XKF1",f) for f in("PN","PE","PD")],"EKF innovations":[("XKF3",f) for f in("IVN","IVE","IVD","IPN","IPE","IPD")],
 "ESC RPM":[("ESC","RPM")],"ESC temperature":[("ESC","Temp")],"ESC current":[("ESC","Curr")],"Board voltage":[("POWR","Vcc")],"CPU load":[("PM","Load")],
 "Compass field":[],"Flight mode number":[("MODE","ModeNum")],
 "Motor / servo outputs":[("RCOU",f"C{i}") for i in range(1,15)],
 "Vibration":[("VIBE",a) for a in ("VibeX","VibeY","VibeZ")],
 "EKF test ratios":[(m,f) for m in("XKF4","NKF4") for f in("SV","SP","SH","SM")]}
COMPUTED={"Compass field":("MAG",()),"Rate tracking error":("RATE",(("RDes","R"),("PDes","P"),("YDes","Y")))}
def inst_of(name,row): return 0 if name.startswith("PID") else row.get("I",row.get("Instance",row.get("Inst",row.get("IMU",row.get("C",0)))))
def thin(t,v,n=1000):
    """Keep each bucket's min and max so spikes survive."""
    if len(t)<=2*n: return list(t),list(v)
    step=len(t)//n+1; keep=[]
    for i in range(0,len(t),step):
        r=range(i,min(i+step,len(t)))
        keep+=sorted({min(r,key=v.__getitem__),max(r,key=v.__getitem__)})
    return [t[i] for i in keep],[v[i] for i in keep]
def scale(defs,label,v):
    """Apply the log's MULT to raw fields. Formats c/C/e/E/L are already scaled by the decoder."""
    m,_,f=label.split(" #")[0].partition("."); d=defs.get(m)
    if not d or f=="CurrTot" or f not in d["fields"]: return v
    k=d["fields"].index(f); mult=d["multipliers"].get(f)
    if not mult or d["format"][k] in "cCeEL" or abs(mult-1)<1e-9: return v
    return [round(x*mult,6) for x in v]
def build(path,listener=None):
    want={}
    for g,l in GROUPS.items():
        for m,f in l: want.setdefault(m,[]).append((g,f))
    data={}; texts=[]
    def add(g,label,t,v):
        a=data.setdefault((g,label),(array("d"),array("d"))); a[0].append(t/1e6); a[1].append(v)
    track=[]; way=[]; origin=[]; mode=[None]; items={}
    def xy(row):
        if not origin: origin.extend((row["Lat"],row["Lng"]))
        k=111195.0
        return [round((row["Lng"]-origin[1])*k*math.cos(math.radians(origin[0])),2),round((row["Lat"]-origin[0])*k,2)]
    bat=[]; amps=[]; thr=[]; rc=[]
    def sink(name,row):
        t=row.get("TimeUS")
        if t is None: return
        if name=="MSG": texts.append((t,row.get("Message","")))
        if name in("BAT","CURR") and not inst_of(name,row):
            if row.get("Volt") is not None: bat.append((t,row["Volt"]))
            if row.get("Curr") is not None: amps.append(row["Curr"])
        if name=="RCIN": rc.append((row.get("C1"),row.get("C2"),row.get("C3"),row.get("C4"),row.get("C5"),row.get("C6"),row.get("C7"),row.get("C8")))
        if name=="CTUN" and row.get("ThO") is not None: thr.append(row["ThO"])
        i=inst_of(name,row); sfx=f" #{i}" if i else ""
        if name=="GPS" and not i and (row.get("Status") or 0)>=3 and row.get("Lat") is not None: track.append([t/1e6]+xy(row))
        if name=="CMD" and row.get("CNum") is not None:
            items[row["CNum"]]={k:row.get(k) for k in("CNum","CId","Lat","Lng","Alt")}
        if name=="MAG" and None not in (row.get("MagX"),row.get("MagY"),row.get("MagZ")): add("Compass field",f"MAG.length{sfx}",t,math.hypot(row["MagX"],row["MagY"],row["MagZ"]))
        if name=="MODE" and row.get("ModeNum") is not None:
            if mode[0] is not None: add("Flight mode number","MODE.ModeNum",t,mode[0])   # step, not a ramp
            mode[0]=row["ModeNum"]
        for g,f in want.get(name,()):
            v=row.get(f)
            if isinstance(v,(int,float)): add(g,f"{name}.{f}{sfx}",t,v)
        for g,(m,prs) in COMPUTED.items():
            if name==m:
                for a,b in prs:
                    if isinstance(row.get(a),(int,float)) and isinstance(row.get(b),(int,float)): add(g,f"{m}.{a}-{b}{sfx}",t,row[a]-row[b])
    kw={"progress":listener.progress,"cancelled":listener.cancelled} if listener else {}
    r=analyze_file(path,sink=sink,**kw); defs=r.pop("definitions")
    ev=[(e["time_us"],e["type"].title()) for e in r["events"]]
    ev+=[(m["time_us"],f"Mode: {m['name'] or m['number']}") for m in r["modes"]]
    ev+=[(e["time_us"],f"ERR subsystem {e['subsystem']} code {e['code']}") for e in r["errors"]]
    ev+=texts
    t0=min([a[0][0] for a in data.values()]+[t/1e6 for t,_ in ev],default=0)
    def unit(label):
        m,_,f=label.split(" #")[0].partition("."); f=f.split("-")[0]
        if f=="CurrTot": return "mAh"
        if label.startswith("MAG.length"): return "mGauss"
        return defs.get(m,{}).get("units",{}).get(f)
    if mode[0] is not None and r["duration_s"] is not None: add("Flight mode number","MODE.ModeNum",max(a[0][-1] for a in data.values())*1e6,mode[0])
    track=[[round(p[0]-t0,2),p[1],p[2]] for p in track[::max(1,len(track)//1500)]]
    ch={}
    for (g,label),(t,v) in data.items():
        v=scale(defs,label,v)
        x,y=thin(t,v)
        ch.setdefault(g,[]).append({"name":label,"t":[round(i-t0,3) for i in x],"v":y,"min":min(v),"max":max(v),"mean":sum(v)/len(v),"unit":unit(label)})
    miss={}
    for g in GROUPS:
        if g in ch: continue
        msgs=sorted({m for m,_ in GROUPS[g]}|({COMPUTED[g][0]} if g in COMPUTED else set()))
        miss[g]=(f"message {'/'.join(msgs)} not present in this log" if all(m not in r["messages"] for m in msgs)
                 else "message present, but the mapped fields are not logged by this firmware")
    arm=None; start=None; volts=[None,None]; total=0
    def at(x): n=min(bat,key=lambda b:abs(b[0]-x),default=None); return n[1] if n and abs(n[0]-x)<=5e6 else None
    for e in sorted(r["events"],key=lambda e:e["time_us"]):
        k=e["type"].lower(); x=e["time_us"]
        if k in("arm","armed") and start is None:
            start=x
            if volts[0] is None: volts[0]=at(x)
        elif k in("disarm","disarmed"):
            volts[1]=at(x)
            if start is not None: total+=(x-start)/1e6; start=None
    ch3=int(r["parameters"]["values"].get("RCMAP_THROTTLE") or 3)
    rcv=[c[ch3-1] for c in rc if 1<=ch3<=8 and c[ch3-1]]
    flight={"max_rc_us":max(rcv,default=None),"armed_v":volts[0],"disarmed_v":volts[1],"max_a":max(amps,default=None),
        "max_thr_pct":(max(thr)*(100 if max(thr)<=1.5 else 1)) if thr else None,"duration_s":total or None}
    return json.dumps({"flight":flight,"report":r,"channels":{g:ch[g] for g in GROUPS if g in ch},"missing":miss,"t0_s":t0,"path":track,"origin":origin or None,"mission":[items[k] for k in sorted(items)],
        "timeline":[{"t":round(t/1e6-t0,3),"text":s} for t,s in sorted(ev)]})
def full_series(path,group,t0_s,start,end):
    """Full-resolution samples for one group and time window (seconds on the app's axis)."""
    import mmap
    from .decoder import Log
    want={}
    for m,f in GROUPS[group]: want.setdefault(m,[]).append(f)
    comp=COMPUTED.get(group); out={}
    with open(path,"rb") as fh, mmap.mmap(fh.fileno(),0,access=mmap.ACCESS_READ) as mm:
        for name,row in Log(mm).records():
            t=row.get("TimeUS")
            if t is None or (name not in want and not(comp and name==comp[0])): continue
            rel=t/1e6-t0_s
            if not start<=rel<=end: continue
            i=inst_of(name,row); sfx=f" #{i}" if i else ""
            def put(label,v):
                s=out.setdefault(label,{"t":[],"v":[]}); s["t"].append(round(rel,3)); s["v"].append(v)
            for f in want.get(name,()):
                if row.get(f) is not None: put(f"{name}.{f}{sfx}",row[f])
            if comp and name==comp[0]:
                for a,b in comp[1]:
                    if row.get(a) is not None and row.get(b) is not None: put(f"{name}.{a}-{b}{sfx}",row[a]-row[b])
    from .analysis import analyze_file
    defs=analyze_file(path)["definitions"]
    for label,s in out.items(): s["v"]=list(scale(defs,label,s["v"]))
    return json.dumps(out)
