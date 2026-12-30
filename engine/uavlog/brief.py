"""Short plain-language report (PDF or Word). Header and footer come unchanged from the Pdf/Docx writers."""
import math
from .report import Pdf, nice, esc, pretty, PAL, NAVY, GREY, DOCS, RED, GREEN, BLUE, YELLOW
from .docx import Docx
from .app_api import thin
from .extras import related, profile, flights, satellite, map_error, PAGE
# rule prefix: (plain title, what it means, what to do)
PLAIN={"ATT-TRK":("Direction or tilt did not follow the command","For a short time the aircraft was not where the autopilot wanted it. The log does not show why.","Check the wind on the day, the propellers and motors, then repeat a gentle hover."),
 "IMU-":("Strong vibration","Shaking can confuse the autopilot's motion sensors.","Balance the propellers and check the motors and the autopilot mounting."),
 "GPS-":("Weak GPS signal","Position holding can become less accurate.","Check the GPS antenna has a clear view of the sky."),
 "BAT-":("Low battery voltage","There may be less power in reserve than expected.","Charge and test the battery and check its connectors."),
 "MAG-":("Compass disturbance","The aircraft may misjudge which way it is facing.","Check the compass position and nearby wiring, then recalibrate."),
 "EKF-":("Position estimate was uncertain","The autopilot had trouble agreeing on position or heading.","Check the GPS and compass before the next flight."),
 "MOT-":("Motors working unevenly or at their limit","There may be little spare control power.","Check weight balance, propellers and motors."),
 "DRIFT-":("Drifts when level","The aircraft slides even when it reports that it is level.","Hover in calm air facing two opposite ways before changing any setting."),
 "OVR-":("Tilted or turned more than asked","The aircraft swung past the requested angle.","Check motors and balance, then tune with AutoTune."),
 "RTRK-":("Slow to follow turn commands","The turning speed lagged behind the request.","Enable faster logging and tune with AutoTune."),
 "MIX-":("Constant correction by the motors","The aircraft needs a steady push to stay level or on heading.","Check motor mounts, propellers and balance."),
 "SET-MISSION":("Old mission stored far away","Auto mode would fly toward a distant point.","Clear the mission before flying."),
 "SET-BATTFS":("Battery failsafe is off","A low battery will only warn.","Set the battery failsafe actions."),
 "SET-RCTRIM":("Radio calibration has little margin","A small stick offset could move the aircraft.","Repeat radio calibration."),
 "SET-HGTSRC":("Height comes from GPS","Height may be less steady.","Use the barometer unless GPS height is intended."),
 "OSC-":("Shaking or wobble in control","The aircraft corrected back and forth quickly.","Check for loose parts and vibration before changing any tuning."),
 "ALT-":("Height did not follow the command","The aircraft was higher or lower than requested.","Check the battery and height sensor, then repeat a hover."),
 "ERR-5":("Radio signal failsafe recorded","The autopilot reported losing the pilot's radio control.","Range-check the radio and check the receiver and antenna."),
 "ERR-2":("Radio messages arrived late","The autopilot waited too long for the radio receiver.","Check the receiver wiring and antenna."),
 "PWR-":("Autopilot power supply","The autopilot's own power was not steady.","Check the power module and its connectors."),
 "PM-":("Autopilot processor warning","The autopilot was slow or recorded an internal fault.","Review this with an engineer before flying again.")}
SYSTEMS=[("Vibration",("IMU-",),"imu.vibration_clipping"),("Battery",("BAT-","SET-BATTFS"),"battery.power"),("GPS",("GPS-",),"gps.quality"),("Compass",("MAG-",),"compass.field"),
 ("Motors",("MOT-","MIX-"),"motor.outputs"),("Flight control",("ATT-","OSC-","ALT-","OVR-","RTRK-","DRIFT-"),"attitude.tracking"),("Position estimate",("EKF-",),"ekf.health"),("Radio",("ERR-2","ERR-5","ERR-8"),"rc.link"),("Autopilot power",("PWR-",),"power.board"),
 ("Set-up",("SET-",),"setup.safety")]
def clock(s): s=max(s,0); return f"{int(s//60):02d}:{int(s%60):02d}"
def dur(s): return "Not available" if s is None else f"{int(s//60)} min {int(s%60)} s"
def num(v): return f"{v:.2f}".rstrip("0").rstrip(".")
def app_colors(got):
    """got: [(series, group list)]. Each trace keeps the colour it has in the app graph; no colour repeats."""
    used=[]
    for s,group in got:
        i=next(k for k,x in enumerate(group) if x is s)
        while i%len(PAL) in used and len(used)<len(PAL): i+=1
        used.append(i%len(PAL))
    return [PAL[i] for i in used]
def draw(P,title,series,unit,modes,spans,colors):
    """series: (label,t,v). White background, mode strip on top, legend with min/max/average."""
    hgt=108; rows=(len(series)+1)//2; P.need(hgt+rows*9+66); P.y-=14
    P.op(f"BT /F2 10 Tf {NAVY[0]} {NAVY[1]} {NAVY[2]} rg {P.L} {P.y:.1f} Td ({esc(title+' ['+unit+']')}) Tj ET")
    x0=P.L+32; w=P.cw-36; y1=P.y-18; y0=y1-hgt
    t0=min(t[0] for _,t,_ in series); t1=max(max(t[-1] for _,t,_ in series),t0+1); v0=min(min(v) for _,_,v in series); v1=max(max(v) for _,_,v in series); v1=v1 if v1>v0 else v0+1; v0,v1=nice(v0,v1)
    X=lambda a:x0+(min(max(a,t0),t1)-t0)/(t1-t0)*w; Y=lambda b:y0+(b-v0)/(v1-v0)*hgt
    say=lambda x,y,s,c=(0,0,0),z=6.5:P.op(f"BT /F1 {z} Tf {c[0]} {c[1]} {c[2]} rg {x:.1f} {y:.1f} Td ({esc(s)}) Tj ET")
    for k,(a,name) in enumerate(modes):
        b=modes[k+1][0] if k+1<len(modes) else t1
        if b>t0 and a<t1:
            P.op(f"{'0.80 0.89 0.98' if k%2 else '0.99 0.93 0.70'} rg {X(a):.1f} {y1+1:.1f} {X(b)-X(a):.1f} 9 re f")
            if X(b)-X(a)>30: say(X(a)+2,y1+3,str(name).title())
    P.op(f"1 g {x0:.1f} {y0:.1f} {w:.1f} {hgt} re f")
    for a,b in spans: P.op(f"1 0.85 0.85 rg {X(a):.1f} {y0:.1f} {max(X(b)-X(a),2):.1f} {hgt} re f")
    for k in range(5):
        gy=y0+k*hgt/4; gx=x0+k*w/4
        P.op(f"0.87 G 0.3 w {x0:.1f} {gy:.1f} m {x0+w:.1f} {gy:.1f} l S {gx:.1f} {y0:.1f} m {gx:.1f} {y1:.1f} l S")
        say(P.L,gy-2,f"{v0+k*(v1-v0)/4:.4g}"); say(gx-9,y0-9,clock(t0+k*(t1-t0)/4))
    P.op(f"0.6 G 0.5 w {x0:.1f} {y0:.1f} {w:.1f} {hgt} re S")
    for i,(_,t,v) in enumerate(series):
        c=colors[i]; tt,vv=thin(t,v,500)
        P.op(f"{c[0]} {c[1]} {c[2]} RG 0.9 w "+" ".join(f"{X(a):.1f} {Y(b):.1f} {'m' if k==0 or a-tt[k-1]>20 else 'l'}" for k,(a,b) in enumerate(zip(tt,vv)))+" S")
    say(x0+w/2-40,y0-17,"Time since start (min:sec)")
    ly=y0-28
    for i,(lab,_,_) in enumerate(series):
        c=colors[i]; x=x0+(i%2)*w/2; y=ly-(i//2)*9
        P.op(f"{c[0]} {c[1]} {c[2]} rg {x:.1f} {y:.1f} 8 4 re f"); say(x+11,y,lab,z=7)
    P.y=ly-(rows-1)*9-5
def draw_path(P,title,flight):
    """Top view used without a satellite image: north up, same scale east and north."""
    pts=flight["pts"]; es=[q[0] for q in pts]; ns=[q[1] for q in pts]
    ce=(min(es)+max(es))/2; cn=(min(ns)+max(ns))/2
    marks=[(l,n,q,{"A":GREEN,"H":BLUE,"L":RED}[l]) for l,n,q in flight["keys"]]
    if isinstance(P,Docx):
        ce,cn=10*round(ce/10),10*round(cn/10)   # round axis numbers
        far=max(max(abs(v-cn) for v in ns),max(abs(v-ce) for v in es)/2)
        half=10*(int(far*1.1//10)+1)   # the Word chart is twice as wide as it is tall
        P.graph(title,[("Flight path",es,ns)]+[(f"{l} {n}",[q[0]],[q[1]]) for l,n,q,_ in marks],"m north",
          lim=(ce-2*half,ce+2*half,cn-half,cn+half),xlabel="m east",colors=[NAVY]+[c for *_,c in marks]); return
    w=P.cw; hgt=210; P.need(hgt+30); P.text(title,9.5,True,NAVY); y0=P.y-hgt-4
    k=min((w-80)/max(max(es)-min(es),4),(hgt-50)/max(max(ns)-min(ns),4))
    X=lambda e:P.L+w/2+(e-ce)*k; Y=lambda n:y0+hgt/2+(n-cn)*k
    say=lambda x,y,t,c=(0,0,0):P.op(f"BT /F2 7 Tf {c[0]} {c[1]} {c[2]} rg {x:.1f} {y:.1f} Td ({esc(t)}) Tj ET")
    P.op(f"1 g 0.82 G 0.5 w {P.L} {y0:.1f} {w:.1f} {hgt} re B")
    P.op(f"{NAVY[0]} {NAVY[1]} {NAVY[2]} RG 1.2 w 1 j "+" ".join(f"{X(e):.1f} {Y(n):.1f} {'m' if i==0 else 'l'}" for i,(e,n) in enumerate(zip(es,ns)))+" S")
    for i,(l,name,q,c) in enumerate(marks):
        x,y=X(q[0]),Y(q[1]); r=4.5-i   # takeoff largest, so a landing on the same spot leaves it visible
        P.op(f"{c[0]} {c[1]} {c[2]} rg {x-r:.1f} {y-r:.1f} {2*r} {2*r} re f")
        lx=P.L+8+i*110; P.op(f"{c[0]} {c[1]} {c[2]} rg {lx:.1f} {y0+8:.1f} 6 6 re f"); say(lx+9,y0+9,f"{name}, {q[2]:.1f} m high")
    step=next((s for s in(1,2,5,10,20,50,100,200,500,1000,2000) if s*k>=40),5000)
    sx=P.L+w-14-step*k; P.op(f"0 G 1 w {sx:.1f} {y0+10:.1f} m {sx+step*k:.1f} {y0+10:.1f} l S"); say(sx,y0+14,f"{step} m")
    say(P.L+w-18,y0+hgt-12,"N"); P.op(f"0 G 1 w {P.L+w-15.5} {y0+hgt-32:.1f} m {P.L+w-15.5} {y0+hgt-15:.1f} l S 0 g {P.L+w-18.5} {y0+hgt-19:.1f} m {P.L+w-15.5} {y0+hgt-14:.1f} l {P.L+w-12.5} {y0+hgt-19:.1f} l f")
    P.y=y0-6
def make(bundle,generated,writer=Pdf,map_key=None,fetch=None):
    r=bundle["report"]; t0=bundle.get("t0_s",0); P=writer(); ch=bundle.get("channels",{}); fl=r.get("flight_summary") or {}; fw=r["firmware"]
    fs=[f for m in r["diagnostics"] for f in m["findings"]]; st={m["module"]:m["status"] for m in r["diagnostics"]}
    air=[f for f in fs if f["phase"]!="disarmed"]; rel=lambda us:us/1e6-t0
    na=lambda k,u:"Not available" if fl.get(k) is None else f"{fl[k]:.1f} {u}"
    P.text("Flight Report",18,True,NAVY)
    P.text(f"{len(set(f['title'] for f in air))} item(s) to check before the next flight" if air else "The automatic checks raised nothing while the motors were armed",12,True,(.75,.4,0) if air else (0,.45,.2))
    P.text("This report cannot confirm that the aircraft is safe to fly. It only shows what the recorded data and automatic checks found.",8,color=GREY)
    P.h("Flight details")
    bats=next((m["measurements"].get("instances",{}) for m in r["diagnostics"] if m["module"]=="battery.power"),{})
    used="; ".join(f"Battery {int(i)+1}: {b['recorded_CurrTot']:.0f} mAh" for i,b in bats.items() if b["recorded_CurrTot"] is not None) or "Not available"
    P.table(["Item","Value"],[["Aircraft",f"{fw['vehicle'] or 'Not available'}, {', '.join(fw['frame']) or 'frame not logged'}"],["Software version",fw["version"] or "Not available"],
      ["Log file",f"{bundle.get('filename') or 'Not available'} ({r['file']['size_bytes']/1048576:.2f} MB)"],["Recording length",dur(r["duration_s"])],["Time in the air",dur(fl.get("airborne_s"))],
      ["Motors armed","; ".join(f"{clock(rel(a))} to {clock(rel(b))}" for a,b in r.get("armed_intervals_us",[])) or "Not recorded"],
      ["Flight modes","; ".join(dict.fromkeys(str(m["name"] or m["number"]).title() for m in r["modes"])) or "Not available"],
      ["Distance over ground",na("distance_m","m")],["Top speed",na("max_ground_speed_m_s","m/s")],["Highest point above home",na("max_altitude_m","m")],["Battery charge used",used]],[1,2.6])
    P.h("System check")
    rows=[]
    for name,pre,mod in SYSTEMS:
        hit=[f for f in air if f["rule_id"].startswith(pre)]
        rows.append([name,"Needs checking" if hit else "Nothing flagged" if st.get(mod)=="evaluated" else "Not checked"])
    P.table(["System","Result"],rows,[1,2.6])
    P.h("What we found and what to do")
    def params(f):
        p=related(f["rule_id"],r["parameters"]["values"])
        return f"\nRelated parameters to review (current values): {p}. Change only after the cause is confirmed." if p else ""
    shown=set()
    def advice(f):
        new=[a for a in f.get("parameter_advice",[]) if (a["name"],str(a["suggested"])) not in shown]
        shown.update((a["name"],str(a["suggested"])) for a in new)
        return "".join(f"\nParameter {a['name']}: now {'not recorded' if a['current'] is None else format(a['current'],'.6g')}, suggested {a['suggested']}. {a['precondition'] or a['basis']}." for a in new)
    groups={}
    for f in fs: groups.setdefault((f["title"],f["phase"]=="disarmed"),[]).append(f)
    for (title,after),g in sorted(groups.items(),key=lambda x:x[0][1]):
        f=g[0]; key=next((k for k in PLAIN if f["rule_id"].startswith(k)),None)
        name,mean,todo=PLAIN.get(key,(title,f["explanation"],f["recommended_action"]))
        P.text(f"{name}  -  {'After motors stopped' if after else f['severity'].title()+' priority'}",10,True,GREY if after else (.75,.35,0))
        P.text(f"{mean}\nWhen: {', '.join(clock(rel(x['start_us'])) for x in g)}. Reading: {f['messages'][0]}.{f['fields'][0]} = {f['measured']['value']} {f['measured']['unit']}.\nWhat to do: {todo}{params(f)}{advice(f)}\nGuide: {DOCS.get(f['category'],DOCS['other'])}",8.5,gap=2)
    if not fs: P.text("No items to list.")
    else: P.link(f"Parameter meanings: {PAGE}",PAGE)
    P.pages.append([]); P.y=P.H-P.TOP
    P.h("Flight graphs")
    modes=[(rel(m["time_us"]),m["name"] or m["number"]) for m in r["modes"]]
    modes=[m for i,m in enumerate(modes) if i==0 or m[1]!=modes[i-1][1]]
    if modes and writer is Docx: P.text("Flight modes: "+"; ".join(f"{str(n).title()} from {clock(max(a,0))}" for a,n in modes),8,color=GREY)
    by={s["name"]:(s,g) for g,l in ch.items() for s in l}
    of=lambda n:(by[n][0],ch[by[n][1]])
    def graph(title,unit,lines,note):
        got=[(lab,by[n]) for n,lab in lines if n in by]
        if not got: P.text(f"{title}: not available in this log.",8,color=GREY); return
        ser=[(f"{lab} (Min: {num(s['min'])}  Max: {num(s['max'])}  Mean: {num(s['mean'])})",s["t"],s["v"]) for lab,(s,_) in got]
        names={g for _,(_,g) in got}; colors=app_colors([of(n) for n,_ in lines if n in by])
        spans=[(rel(f["start_us"]),rel(f["end_us"] or f["start_us"])) for f in fs if names&set(f.get("graph_groups",[]))]
        if writer is Docx: P.graph(f"{title} [{unit}]",ser,unit,hgt=80+11*max(len(ser)-2,0),spans=spans,xlabel="Time since start (seconds)",colors=colors)
        else: draw(P,title,ser,unit,modes,spans,colors)
        marked=" Thicker parts of the lines" if writer is Docx else " Pink areas"
        P.text(note+(marked+" mark an item listed above." if spans else ""),8,color=GREY)
    meas={m["module"]:m["measurements"] for m in r["diagnostics"]}
    def obs(t): return "Observation: "+t
    def track(n):
        m=meas.get("attitude.tracking",{}).get(n)
        return obs(f"in the air, actual {n.lower()} was typically within {m['rms_deg']:.1f} deg of the request (largest gap {m['max_deg']:.1f} deg).") if m else "Observation: not enough data to compare."
    alt=meas.get("control.altitude",{}).get("max_altitude_error_m")
    graph("CTUN / BARO - Altitude","m",[(n,n) for n in("CTUN.DAlt","CTUN.Alt","BARO.Alt")],obs(f"largest gap between requested and actual height in the air was {alt:.1f} m." if alt is not None else "height tracking could not be measured.")+" BARO.Alt uses its own zero point.")
    motor=meas.get("motor.outputs",{}); sp=motor.get("mean_output_spread_fraction_of_range"); sat=motor.get("saturated_fraction")
    mtxt=obs((f"average motor outputs in flight differed by {100*sp:.1f}% of the output range. " if sp is not None else "")+(f"A motor was at its maximum for {100*sat:.1f}% of armed time." if sat is not None else "Motor limits could not be checked."))
    for a,b in((1,7),(7,13)):
        lines=[(f"RCOU.C{i}",f"RCOU.C{i}") for i in range(a,b) if by.get(f"RCOU.C{i}",({"max":0},0))[0]["max"]>0]
        if lines: graph(f"RCOU - Motor outputs C{a} to C{b-1}","us",lines,mtxt)
    v=by.get("BAT.Volt #1",by.get("BAT.Volt"))
    graph("BAT - Voltage","V",[("BAT.Volt","BAT[0].Volt"),("BAT.Volt #1","BAT[1].Volt")],obs(f"voltage ranged from {v[0]['max']:.1f} V down to {v[0]['min']:.1f} V." if v else "no voltage data."))
    cur=[(n,l) for n,l in(("BAT.Curr","BAT[0].Curr"),("BAT.Curr #1","BAT[1].Curr")) if n in by and by[n][0]["max"]>0]
    graph("BAT - Current","A",cur,obs(f"highest current drawn was {max(by[n][0]['max'] for n,_ in cur):.1f} A." if cur else "current was not measured."))
    pk=meas.get("imu.vibration_clipping",{}); peaks=pk.get("peak_vibration_m_s2",{}); clips=pk.get("clip_counter_increase",{})
    graph("VIBE - Vibration (IMU 0)","m/s/s",[(f"VIBE.Vibe{a}",f"VIBE.Vibe{a}") for a in"XYZ"],obs(f"highest armed vibration on any sensor was {max(peaks.values()):.1f} m/s/s (guidance: below 30); clipping count increase: {sum(clips.values()):.0f}." if peaks else "not available."))
    for n in("Roll","Pitch","Yaw"): graph(f"ATT - {n}","deg",[(f"ATT.Des{n}",f"ATT.Des{n}"),(f"ATT.{n}",f"ATT.{n}")],track(n))
    for n,k in(("Roll","R"),("Pitch","P"),("Yaw","Y")):
        graph(f"RATE - {n}","deg/s",[(f"RATE.{k}Des",f"RATE.{k}Des"),(f"RATE.{k}",f"RATE.{k}")],"RATE shows how quickly the aircraft turned compared with the request.")
    g=meas.get("gps.quality",{})
    graph("GPS - Satellites","count",[("GPS.NSats","GPS.NSats")],obs(f"fewest satellites while armed: {min(g['min_satellites'].values())}; worst HDop: {max(g['max_hdop'].values()):.2f}." if g.get("min_satellites") and g.get("max_hdop") else "not available."))
    graph("GPS - Ground speed","m/s",[("GPS.Spd","GPS.Spd")],obs("speed over the ground; small values near zero are normal GPS noise."))
    graph("XKF4 - EKF test ratios","ratio",[(f"XKF4.{f}",f"XKF4.{f}") for f in("SV","SP","SH","SM")],"Low values mean the sensors agreed with each other.")
    # flight path, takeoff coordinates
    path=bundle.get("path") or []; o=bundle.get("origin")
    P.need(330); P.h("Flight Path and takeoff location")
    if len(path)>1 and o:
        ll=lambda p:(o[0]+p[2]/111195.0,o[1]+p[1]/(111195.0*math.cos(math.radians(o[0]))))
        url=lambda a:f"https://www.google.com/maps?q={a[0]:.7f},{a[1]:.7f}"
        near=lambda t:min(path,key=lambda p:abs(p[0]-t))
        rows=[]; marks=[]
        for k,(a,b) in enumerate(fl.get("airborne_intervals_us",[])):
            p,q=near(rel(a)),near(rel(b)); marks+=[(f"Takeoff {k+1}",[p[1]],[p[2]]),(f"Landing {k+1}",[q[1]],[q[2]])]
            rows.append([f"Flight {k+1}",f"{ll(p)[0]:.7f}, {ll(p)[1]:.7f}",f"{ll(q)[0]:.7f}, {ll(q)[1]:.7f}",dur((b-a)/1e6)])
        if rows:
            P.table(["Flight","Takeoff (lat, lon)","Landing (lat, lon)","Time in air"],rows,[1,2.3,2.3,1.3])
            for k,(a,b) in enumerate(fl.get("airborne_intervals_us",[])): P.link(f"Open takeoff {k+1} in Google Maps: {url(ll(near(rel(a))))}",url(ll(near(rel(a)))))
        for k,f in enumerate(flights(bundle)):
            title=f"Flight {k+1}: Flight Path, distance flown {f['pts'][-1][3]:.0f} m, highest {max(q[2] for q in f['pts']):.1f} m"
            img=None; why="no Google Maps API key was entered"
            if map_key:
                try: img=satellite(o,f,map_key,fetch)
                except Exception as e: why=map_error(e)
            if img:
                P.need(270); P.text(title,9.5,True,NAVY); P.photo(img[0],P.cw*.86,P.cw*.43,[(x,y,f"{l} {h:.1f} m") for x,y,l,h in img[1]])
                P.text("Yellow: flight path seen from above. A takeoff, H highest point, L landing. Imagery from Google Maps.",7,color=GREY)
            else:
                draw_path(P,title,f); P.text(f"Satellite image not included: {why}.",8,color=GREY)
            P.table(["Point","Meaning","Height (m)","Distance flown (m)"],[[l,n,f"{q[2]:.1f}",f"{q[3]:.0f}"] for l,n,q in f["keys"]],[.6,2.4,1,1.4])
    else: P.text("No GPS position data to show.")
    P.h("Flight mission")
    mi=bundle.get("mission") or []; CMD={16:"Waypoint",20:"Return to launch",21:"Land",22:"Takeoff",178:"Change speed",19:"Loiter for a time"}
    auto=any(str(m["name"]).upper()=="AUTO" for m in r["modes"])
    if mi:
        P.text("Mission items stored on the autopilot. "+("AUTO mode was used." if auto else "AUTO mode was not used, so this mission was not flown automatically.")+" Item 0 is normally the home position.")
        P.table(["No.","Command","Latitude","Longitude","Altitude (m)"],[[str(m["CNum"]),CMD.get(m["CId"],f"Command {m['CId']}"),f"{m['Lat']:.7f}" if m["Lat"] else "-",f"{m['Lng']:.7f}" if m["Lng"] else "-",f"{m['Alt']:.1f}"] for m in mi[:12]],[.6,2,1.5,1.5,1])
    else: P.text("No mission items were recorded in this log.")
    msgs=[]; seen=set()
    for e in bundle.get("timeline",[]):
        t=e["text"]
        if t not in seen and any(w in t for w in("PreArm","Failsafe","Crash","Error")): seen.add(t); msgs.append([clock(e["t"]),t])
    if msgs:
        P.h("Onboard messages (MSG)"); P.table(["Time","Message"],msgs[:10],[1,6])
    cols=profile(bundle)
    if cols:
        P.need(185); P.h("Flight profile")
        P.table(["Stage"]+[f"Flight {i+1}" for i in range(len(cols))],[[key]+[c[key] for c in cols] for key in cols[0]],[1.2]+[2]*len(cols))
    return P.build(pretty(generated),f"Doc ULI-{r['file']['sha256'][:8].upper()}")
