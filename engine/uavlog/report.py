"""Offline PDF engineering report in the Yottec office report format (A4, margins/header/footer measured from the supplied .docx).
Standard Times fonts are used; Georgia is not embeddable, so headings use Times-Bold (documented limitation)."""
import json, zlib, struct, math
from importlib.resources import files
from .rootcause import LABELS
from .engsum import engineering_summary
from .app_api import thin
AUTHOR="Rohit Kumar Rathore"; EMAIL="RohitRathore.uavision@gmail.com"; COMPANY="YOTTEC SYSTEMS PVT LTD."; ROLE="UAV System Engineer"
# Report theme: the logo's colours. NAVY is the primary (the logo's indigo).
NAVY=(0.235,0.184,0.510); GREY=(.353,.352,.420)
RED=(0.898,0.122,0.157); YELLOW=(0.965,0.929,0.086); GREEN=(0.055,0.604,0.286); BLUE=(0.122,0.612,0.843); MAROON=(0.592,0.118,0.361)
STRIPE=(RED,YELLOW,GREEN,BLUE,NAVY,MAROON)
TINT=(.953,.945,.980); RULE=(.800,.780,.880)
SEVC={"critical":(.7,0,0),"high":(.85,.25,0),"medium":(.7,.5,0),"low":(0,.4,.7),"informational":(.3,.3,.3),"insufficient_data":(.4,.4,.4)}
# Trace colours: the same list, in the same order, as the app graphs (palette in MainActivity.kt).
PAL=[tuple(round(int(h[i:i+2],16)/255,3) for i in (0,2,4)) for h in
  "FF3B30 00C853 FFD600 2979FF FF9100 B04CFF 00E5FF FF80AB C6FF00 A9745B 00A38C FF00E5 90CAF9 B0BEC5 C2185B 8D8E20".split()]
def wrap(t,n):
    out=[]
    for para in str(t).split("\n"):
        line=""
        for w in para.split(" "):
            while len(w)>n: out.append(w[:n]); w=w[n:]
            if line and len(line)+len(w)+1>n: out.append(line); line=w
            else: line=f"{line} {w}" if line else w
        out.append(line)
    return out
def esc(t): return str(t).replace("\u2502","|").replace("\u2013","-").encode("latin-1","replace").decode("latin-1").replace("\\","\\\\").replace("(","\\(").replace(")","\\)")
def logo():
    p=files("uavlog").joinpath("assets"); m=json.loads(p.joinpath("logo.json").read_text())
    return m["w"],m["h"],p.joinpath("logo_rgb.z").read_bytes(),p.joinpath("logo_a.z").read_bytes()
def png():
    """Logo as RGBA PNG, built from the same pixels as the PDF."""
    w,h,rgb,al=logo(); c=zlib.decompress(rgb); a=zlib.decompress(al)
    raw=b"".join(b"\0"+b"".join(c[3*(y*w+x):3*(y*w+x)+3]+a[y*w+x:y*w+x+1] for x in range(w)) for y in range(h))
    ch=lambda t,d:struct.pack(">I",len(d))+t+d+struct.pack(">I",zlib.crc32(t+d))
    return b"\x89PNG\r\n\x1a\n"+ch(b"IHDR",struct.pack(">IIBBBBB",w,h,8,6,0,0,0))+ch(b"IDAT",zlib.compress(raw))+ch(b"IEND",b"")
def nice(lo,hi):
    """Round axis limits to 4 equal, readable steps."""
    raw=(hi-lo)/4 or 0.25; e=10**math.floor(math.log10(raw))
    for m in(1,2,2.5,5,10,20,25,50):
        a=math.floor(lo/(m*e))*m*e
        if a+4*m*e>=hi: return a,a+4*m*e
    return lo,hi
class Pdf:
    W,H=595.28,841.89; L=45.35; R=45.35; TOP=76.55; BOT=65.2
    def __init__(s): s.pages=[[]]; s.y=s.H-s.TOP; s.cw=s.W-s.L-s.R
    def link(s,label,url):
        s.text(label,8.5,color=(0,.3,.8))
        if not hasattr(s,"links"): s.links={}
        s.links.setdefault(len(s.pages)-1,[]).append((s.y,url))
    def need(s,h):
        if s.y-h<s.BOT: s.pages.append([]); s.y=s.H-s.TOP
    def op(s,x): s.pages[-1].append(x)
    def text(s,t,size=9.5,bold=False,color=(0,0,0),indent=0,gap=2.5,x=None,width=None):
        n=int(((width or s.cw)-indent)/(size*(.5 if bold else .46)))
        for ln in wrap(t,n):
            s.need(size+gap); s.y-=size+gap
            s.op(f"BT /F{2 if bold else 1} {size} Tf {color[0]} {color[1]} {color[2]} rg {(x if x is not None else s.L)+indent:.1f} {s.y:.1f} Td ({esc(ln)}) Tj ET")
    def h(s,t,size=12): s.y-=7; s.need(30); s.text(t,size,True,NAVY); s.op(f"0.5 w {RULE[0]} {RULE[1]} {RULE[2]} RG {s.L} {s.y-2:.1f} m {s.L+s.cw} {s.y-2:.1f} l S {RED[0]} {RED[1]} {RED[2]} rg {s.L} {s.y-3:.1f} 36 2 re f"); s.y-=3
    def table(s,head,rows,widths,size=8):
        tot=sum(widths); ws=[w*s.cw/tot for w in widths]
        def row(cells,fill,color,bold):
            lines=[wrap(c,int((w-6)/(size*(.5 if bold else .46)))) for c,w in zip(cells,ws)]; hgt=max(len(l) for l in lines)*(size+2)+4
            s.need(hgt); y1=s.y; s.y-=hgt; x=s.L
            for ls,w in zip(lines,ws):
                if fill: s.op(f"{fill[0]} {fill[1]} {fill[2]} rg {x:.1f} {s.y:.1f} {w:.1f} {hgt:.1f} re f")
                s.op(f"{RULE[0]} {RULE[1]} {RULE[2]} RG 0.4 w {x:.1f} {s.y:.1f} {w:.1f} {hgt:.1f} re S")
                for k,l in enumerate(ls): s.op(f"BT /F{2 if bold else 1} {size} Tf {color[0]} {color[1]} {color[2]} rg {x+3:.1f} {y1-(k+1)*(size+2):.1f} Td ({esc(l)}) Tj ET")
                x+=w
        row(head,NAVY,(1,1,1),True)
        for i,r in enumerate(rows): row(r,TINT if i%2 else None,(0,0,0),False)
        s.y-=6
    def image(s,x,ytop,w):
        lw,lh,_,_=logo(); hh=w*lh/lw; s.op(f"q {w:.1f} 0 0 {hh:.1f} {x:.1f} {ytop-hh:.1f} cm /Im1 Do Q"); return hh
    def photo(s,jpg,w,h,labels=()):
        """JPEG placed unaltered, with small value labels on top."""
        i=2
        while jpg[i+1] not in(0xC0,0xC1,0xC2): i+=2+int.from_bytes(jpg[i+2:i+4],"big")
        if not hasattr(s,"maps"): s.maps=[]
        s.maps.append((int.from_bytes(jpg[i+7:i+9],"big"),int.from_bytes(jpg[i+5:i+7],"big"),jpg))
        s.need(h+6); s.y-=h+4; s.op(f"q {w:.1f} 0 0 {h:.1f} {s.L} {s.y:.1f} cm /M{len(s.maps)-1} Do Q")
        for fx,fy,t in labels:
            x=min(max(s.L+fx*w+7,s.L),s.L+w-50); y=min(max(s.y+(1-fy)*h+9,s.y+24),s.y+h-12)
            s.op(f"1 g {x:.1f} {y-2:.1f} {len(t)*3.6+4:.1f} 10 re f BT /F2 7 Tf 0 g {x+2:.1f} {y:.1f} Td ({esc(t)}) Tj ET")
    def graph(s,title,series,unit,hgt=88,spans=(),xlabel="Time (s)",lim=None,colors=None):
        cols=colors or [PAL[i%len(PAL)] for i in range(len(series))]
        pts=[p for _,t,v in series for p in zip(t,v)]
        if not pts: return
        hgt=250 if lim else max(hgt,110); w=250 if lim else s.cw-34
        s.need(hgt+40+9*len(series)); s.text(f"{title}  [{unit or 'unit not recorded in log'}]",8.5,True)
        x0=s.L+34; y1=s.y-4; y0=y1-hgt; s.y=y0-3
        t0,t1,v0,v1=lim or (min(p[0] for p in pts),max(p[0] for p in pts),min(p[1] for p in pts),max(p[1] for p in pts))
        t1=t1 if t1>t0 else t0+1; v1=v1 if v1>v0 else v0+1
        X=lambda a:x0+(a-t0)/(t1-t0)*w; Y=lambda b:y0+(b-v0)/(v1-v0)*hgt
        label=lambda x,y,t:s.op(f"BT /F1 6.5 Tf 0 0 0 rg {x:.1f} {y:.1f} Td ({esc(t)}) Tj ET")
        s.op(f"1 g {x0:.1f} {y0:.1f} {w:.1f} {hgt} re f")
        for a,b in spans:
            if b>=t0 and a<=t1:
                xa=X(max(a,t0)); s.op(f"1 0.85 0.85 rg {xa:.1f} {y0:.1f} {max(X(min(b,t1))-xa,1.2):.1f} {hgt} re f")
        for k in range(5):
            gy=y0+k*hgt/4; s.op(f"0.85 G 0.3 w {x0:.1f} {gy:.1f} m {x0+w:.1f} {gy:.1f} l S"); label(s.L,gy-2,f"{v0+k*(v1-v0)/4:.4g}")
            gx=x0+k*w/4; s.op(f"0.85 G 0.3 w {gx:.1f} {y0:.1f} m {gx:.1f} {y1:.1f} l S"); label(gx-8,y0-8,f"{t0+k*(t1-t0)/4:.4g}")
        s.op(f"0.6 G 0.5 w {x0:.1f} {y0:.1f} {w:.1f} {hgt} re S")
        for i,(n,t,v) in enumerate(series):
            c=cols[i]
            if len(t)==1: s.op(f"{c[0]} {c[1]} {c[2]} rg {X(t[0])-3:.1f} {Y(v[0])-3:.1f} 6 6 re f"); continue
            if xlabel=="Time (s)": t,v=thin(t,v,400)
            s.op(f"{c[0]} {c[1]} {c[2]} RG 0.9 w "+" ".join(f"{X(a):.1f} {Y(b):.1f} {'m' if k==0 or (xlabel=='Time (s)' and len(t)>50 and a-t[k-1]>20) else 'l'}" for k,(a,b) in enumerate(zip(t,v)))+" S")
        s.y-=10; s.text(xlabel,7,x=x0+w/2-20)
        for i,(n,_,_) in enumerate(series):
            s.text(n,7,indent=12,gap=1.5); c=cols[i]; s.op(f"{c[0]} {c[1]} {c[2]} rg {s.L} {s.y+1:.1f} 8 4 re f")
        s.y-=6
    def build(s,date,docno):
        lw,lh,rgb,al=logo(); N=len(s.pages); hh=31.2; ww=hh*lw/lh
        objs=[b"<</Type/Catalog/Pages 2 0 R>>",None,b"<</Type/Font/Subtype/Type1/BaseFont/Times-Roman/Encoding/WinAnsiEncoding>>",b"<</Type/Font/Subtype/Type1/BaseFont/Times-Bold/Encoding/WinAnsiEncoding>>",
          b"<</Type/XObject/Subtype/Image/Width %d/Height %d/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/FlateDecode/SMask 6 0 R/Length %d>>\nstream\n"%(lw,lh,len(rgb))+rgb+b"\nendstream",
          b"<</Type/XObject/Subtype/Image/Width %d/Height %d/ColorSpace/DeviceGray/BitsPerComponent 8/Filter/FlateDecode/Length %d>>\nstream\n"%(lw,lh,len(al))+al+b"\nendstream"]
        def right(t,size,bold,y,col):
            x=s.W-s.R-len(t)*size*(.5 if bold else .46); return f"BT /F{2 if bold else 1} {size} Tf {col[0]} {col[1]} {col[2]} rg {x:.1f} {y:.1f} Td ({esc(t)}) Tj ET"
        kids=[]; maps=getattr(s,"maps",[]); refs="".join(f"/M{j} {7+2*N+j} 0 R" for j in range(len(maps)))
        for i,p in enumerate(s.pages):
            top=s.H-22.7; hx=s.L+ww+8
            hd=[f"q {ww:.1f} 0 0 {hh} {s.L} {top-hh:.1f} cm /Im1 Do Q",f"BT /F2 11 Tf {NAVY[0]} {NAVY[1]} {NAVY[2]} rg {hx:.1f} {top-12:.1f} Td ({esc(COMPANY)}) Tj ET",
              f"BT /F1 8 Tf {GREY[0]} {GREY[1]} {GREY[2]} rg {hx:.1f} {top-24:.1f} Td (UAV Log Intelligence : {AUTHOR}) Tj ET",
              right("UAV Log Analysis Report",11,True,top-12,NAVY),right(f"Date: {date}",8,False,top-24,GREY),
              *[f"{c[0]} {c[1]} {c[2]} rg {s.L+k*s.cw/6:.2f} {top-hh-6:.1f} {s.cw/6:.2f} 2.2 re f" for k,c in enumerate(STRIPE)],
              f"1 w {NAVY[0]} {NAVY[1]} {NAVY[2]} RG {s.L} 34 m {s.W-s.R} 34 l S",
              f"BT /F1 7 Tf {GREY[0]} {GREY[1]} {GREY[2]} rg {s.L} 24 Td ({esc(COMPANY+' | UAV Log Intelligence | Prepared By: '+AUTHOR.upper()+' | '+ROLE+' | '+docno+' Rev A')}) Tj ET",
              right(f"Page {i+1} of {N}",8,False,24,GREY)]
            c="\n".join(hd+p).encode("latin-1","replace"); kids.append(f"{7+2*i} 0 R")
            ann="".join(f"<</Type/Annot/Subtype/Link/Rect[{s.L} {y-2:.1f} {s.W-s.R:.1f} {y+9:.1f}]/Border[0 0 0]/A<</S/URI/URI({u})>>>>" for y,u in getattr(s,"links",{}).get(i,[]))
            ann=f"/Annots[{ann}]" if ann else ""
            objs.append(f"<</Type/Page/Parent 2 0 R/MediaBox[0 0 {s.W} {s.H}]/Resources<</Font<</F1 3 0 R/F2 4 0 R>>/XObject<</Im1 5 0 R{refs}>>>>/Contents {8+2*i} 0 R{ann}>>".encode())
            objs.append(b"<</Length %d>>\nstream\n"%len(c)+c+b"\nendstream")
        for mw,mh,jpg in maps:
            objs.append(b"<</Type/XObject/Subtype/Image/Width %d/Height %d/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length %d>>\nstream\n"%(mw,mh,len(jpg))+jpg+b"\nendstream")
        objs[1]=f"<</Type/Pages/Kids[{' '.join(kids)}]/Count {N}>>".encode()
        out=b"%PDF-1.4\n"; off=[]
        for i,o in enumerate(objs,1): off.append(len(out)); out+=b"%d 0 obj\n"%i+o+b"\nendobj\n"
        x=len(out); out+=b"xref\n0 %d\n0000000000 65535 f \n"%(len(objs)+1)+b"".join(b"%010d 00000 n \n"%o for o in off)
        return out+b"trailer\n<</Size %d/Root 1 0 R>>\nstartxref\n%d\n%%%%EOF"%(len(objs)+1,x)
# general reading for the subsystem; it is not necessarily the source of the threshold
DOCS={"imu":"https://ardupilot.org/copter/docs/common-measuring-vibration.html","compass":"https://ardupilot.org/copter/docs/common-compass-setup-advanced.html","other":"https://ardupilot.org/copter/docs/common-diagnosing-problems-using-logs.html"}
IMPACT={"imu":"Position and altitude estimates can degrade.","compass":"Heading errors can cause circling or poor position hold.","ekf":"Position, velocity or heading estimates may be unreliable.",
 "gps":"Position hold and navigation accuracy can degrade.","battery":"Reduced thrust margin or a battery failsafe.","power":"Autopilot resets or erratic sensors.","system":"Delayed control or logging.",
 "motor":"Reduced control authority.","attitude":"The vehicle may not follow commanded attitude.","oscillation":"Poorer control and added motor load.","drift":"Altitude may not be held.",
 "rc":"Loss of pilot control input.","other":"Depends on the reported condition."}
ABOUT={"Roll":"Desired against actual angle; separation is tracking error.","Pitch":"Desired against actual angle.","Yaw":"Desired against actual heading; wraps at 0/360.",
 "Roll rate":"RATE desired (RDes) against achieved (R).","Pitch rate":"RATE desired (PDes) against achieved (P).","Yaw rate":"RATE desired (YDes) against achieved (Y).",
 "Vibration":"ArduPilot guidance: below 30 m/s/s is normally acceptable.","Altitude":"CTUN is relative to home; barometer is a separate sensor estimate.",
 "GPS altitude":"Height above mean sea level: not comparable with home-relative altitude.","RC input":"Pilot channel pulse widths as received.","Velocity":"EKF velocity north, east and down."}
def fmt(v): return "unavailable" if v is None else v
MON=["Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec"]
def pretty(g):
    try: y,m,d=g[:10].split("-"); return f"{int(d)} {MON[int(m)-1]} {y}"
    except Exception: return g
def make_pdf(bundle,generated,groups=None,writer=Pdf):
    r=bundle["report"]; t0=bundle.get("t0_s",0.0); ts=lambda us:"unavailable" if us is None else f"{us/1e6-t0:.2f} s"
    P=writer(); fw=r["firmware"]; q=r["quality"]; fs=[f for m in r["diagnostics"] for f in m["findings"]]; sm=r.get("engineering_summary") or engineering_summary(r)
    SEVO=["critical","high","medium","low","informational","insufficient_data"]; fs.sort(key=lambda f:(SEVO.index(f["severity"]),f["start_us"]))
    P.y-=40; P.image(P.L+(P.cw-150)/2,P.y,150); P.y-=150*384/439+34
    for t,sz in(("UAV Log Intelligence",26),("Engineering Flight-Log Investigation Report",15)): P.y-=4; P.text(t,sz,True,NAVY,x=P.L,indent=0)
    P.y-=12; P.table(["Item","Value"],[["Vehicle",fmt(fw["vehicle"])+f" (identification: {fw['certainty']})"],["Firmware",fmt(fw["version"])],["Log SHA-256",r["file"]["sha256"]],
      ["Report generated (UTC)",generated],["Prepared by",AUTHOR],["Email",EMAIL],["Organisation",COMPANY]],[1,3],10)
    P.text("Measured facts, engineering interpretations and recommendations are labelled separately. Findings are evidence-based observations from a deterministic rule engine, not confirmed faults. Unavailable data is shown as unavailable.",9,color=GREY)
    P.pages.append([]); P.y=P.H-P.TOP
    P.h("1. Flight metadata")
    P.table(["Item","Value"],[["Vehicle type",fmt(fw["vehicle"])],["Firmware",fmt(fw["version"])],["Frame text",", ".join(fw["frame"]) or "unavailable"],["Original file",bundle.get("filename") or "Not available"],["File size",f"{r['file']['size_bytes']/1048576:.2f} MB"],
      ["Log time span",("unavailable" if r["duration_s"] is None else f"{r['duration_s']:.1f} s")+" (log duration, not flight time)"],["Flight modes","; ".join(f"{ts(m['time_us'])} {m['name'] or m['number']}" for m in r["modes"]) or "unavailable"]],[1,3])
    arms=r.get("armed_intervals_us") or []
    P.text("Armed intervals: "+("; ".join(f"{ts(a)} to {ts(b)} ({(b-a)/1e6:.1f} s)" for a,b in arms) or "not recorded")+" (armed time, not airborne time).")
    fl=r.get("flight_summary") or {}
    val=lambda k,u:"Not available" if fl.get(k) is None else f"{fl[k]:.1f} {u}"
    P.table(["Flight measure","Value (calculated)"],[["Airborne time",val("airborne_s","s")],["Ground distance",val("distance_m","m")],["Maximum ground speed",val("max_ground_speed_m_s","m/s")],["Maximum altitude (CTUN)",val("max_altitude_m","m")],["Maximum climb rate (GPS)",val("max_climb_m_s","m/s")],["Maximum descent rate (GPS)",val("max_descent_m_s","m/s")]],[2,3])
    bats=next((m["measurements"].get("instances",{}) for m in r["diagnostics"] if m["module"]=="battery.power"),{})
    na=lambda v,fm="{:.2f}":"Not available" if v is None else fm.format(v)
    if bats: P.table(["Battery","Start V","Minimum V","Peak A","Consumed mAh"],[[str(int(i)+1),na(b["first_voltage"]),na(b["min_voltage"]),na(b["max_current"]),na(b["recorded_CurrTot"],"{:.0f}")] for i,b in bats.items()],[1,1,1,1,1.3])
    P.h("2. Executive engineering summary")
    P.text(f"Findings: {sm['total']} ("+", ".join(f"{k} {v}" for k,v in sorted(sm['counts'].items()))+f"). Data quality: {sm['data_quality']}. Affected subsystems: {', '.join(sm['affected_subsystems']) or 'none'}.")
    for a in sm["primary_anomalies"]: P.text(f"- [{a['severity'].upper()}] {a['title']} ({a['id']}, phase {a['phase']})",indent=8)
    for b in sm["strongest_explanations"]: P.text(f"Best-supported explanation ({b['investigation']}): {b['hypothesis']} [{b['label']}]",indent=8)
    P.text("Categories: "+"; ".join(f"{c['title']}: {c['status']}" for c in sm["categories"]),indent=8)
    P.text(sm["safety_statement"],9,True)
    P.h("3. Data-quality assessment"); P.text(f"Status: {q['status']}; records: {q['records']}; skipped bytes: {q['skipped_bytes']}; truncated: {q['truncated']}\nWarnings: {'; '.join(q['warnings']) or 'none'}\nBIN files carry no checksum: silent corruption cannot be excluded.")
    P.text("\n".join(f"{m['module']}: {m['status']}"+(f" ({m['reason']})" if m.get("reason") else "") for m in r["diagnostics"]),8.5)
    P.h("4. Flight timeline"); ev=sorted(r["events"],key=lambda e:e["time_us"]); P.text("Phases identified: prearm / armed / disarmed only (finer phases are not identified).")
    P.text("\n".join(f"{ts(e['time_us'])}  {e['type']}" for e in ev) or "No arm/disarm events recorded.")
    P.h("5. Engineering findings")
    if fs: P.table(["ID","Severity","Finding","Time","Phase"],[[f["id"],f["severity"],f["title"],ts(f["start_us"]),f["phase"]] for f in fs],[2.2,1.2,4,1.1,1])
    else: P.text("No findings were raised by the implemented rules. This does not establish that the aircraft or flight was healthy.",9,True)
    chs=bundle.get("channels",{})
    for f in fs:
        P.text(f"[{f['severity'].upper()}] {f['title']}  ({f['id']})",10,True,SEVC[f["severity"]])
        P.table(["Item","Detail"],[["Affected parameter",f"{f['messages'][0]}.{f['fields'][0]}"],["MEASURED: value",f"{f['measured']['value']} {f['measured']['unit']}"],
          ["Time / phase",f"{ts(f['start_us'])} to {ts(f['end_us'])}; {f['phase']}"],["Criterion",f["criterion"]],["Basis",f"{f['threshold_source']} ({'project heuristic' if f['heuristic'] else 'documented or recorded criterion'}; verified: {f['source_verified']})"],
          ["INTERPRETATION: why it matters",f["explanation"]],["Possible flight impact",IMPACT.get(f["category"],IMPACT["other"])],["Possible causes",'; '.join(f['potential_causes'])],
          ["Alternatives",'; '.join(f['alternative_explanations'])],["Contradictory evidence",'; '.join(f['contradictory_evidence'])],["Confidence",f"{f['confidence']['level']} ({'; '.join(f['confidence']['reasons'])})"],
          ["RECOMMENDED: action",f["recommended_action"]],["Validation",f["validation_procedure"]],["ArduPilot reference",DOCS.get(f['category'],DOCS['other'])]],[1,3.4])
        g=next((g for g in f.get("graph_groups",[]) if g in chs),None)
        a=f["start_us"]/1e6-t0; b=(f["end_us"] or f["start_us"])/1e6-t0; win=[]
        for c in chs.get(g,[])[:6]:
            p=[(x,y) for x,y in zip(c["t"],c["v"]) if a-10<=x<=b+10]
            if p: win.append((c["name"],[x for x,_ in p],[y for _,y in p]))
        if win: P.graph(f"Evidence for {f['id']}: {g}",win,next((c.get("unit") for c in chs[g] if c.get("unit")),None),spans=[(a,b)])
        else: P.text("No graph data is available for this finding.",8,color=GREY)
    P.pages.append([]); P.y=P.H-P.TOP
    P.h("6. Flight graphs")
    sel=[g for g in chs if not groups or g in groups]
    for g in sel:
        ss=chs[g]; unit=next((c.get("unit") for c in ss if c.get("unit")),None)
        for k in range(0,len(ss),6):
            part=f" ({k//6+1} of {(len(ss)+5)//6})" if len(ss)>6 else ""
            P.graph(g+part,[(c["name"],c["t"],c["v"]) for c in ss[k:k+6]],unit,spans=[(f["start_us"]/1e6-t0,(f["end_us"] or f["start_us"])/1e6-t0) for f in fs if g in f.get("graph_groups",[])])
        if g in ABOUT: P.text(ABOUT[g],8,color=GREY)
    if not sel: P.text("Graph data unavailable.")
    path=bundle.get("path") or []
    if len(path)>1:
        e=[p[1] for p in path]; n=[p[2] for p in path]; half=max(max(e)-min(e),max(n)-min(n),1)/2*1.1; ce=(max(e)+min(e))/2; cn=(max(n)+min(n))/2
        at=lambda t:min(path,key=lambda p:abs(p[0]-t))
        marks=[(f"{lab} {k+1}",[at(a)[1]],[at(a)[2]]) for k,iv in enumerate((r.get("flight_summary") or {}).get("airborne_intervals_us",[])) for lab,a in(("Takeoff",iv[0]/1e6-t0),("Landing",iv[1]/1e6-t0))]
        wp=bundle.get("waypoints") or []
        if wp: marks.append(("Mission waypoints",[w[0] for w in wp],[w[1] for w in wp]))
        P.graph("Flight path (GPS 1, relative to first fix)",[("Track",e,n)]+marks,"m north",xlabel="m east",lim=(ce-half,ce+half,cn-half,cn+half))
    else: P.text("Flight path: not available (fewer than two GPS 3D fixes).")
    if bundle.get("missing"): P.text("Not available in this log: "+"; ".join(f"{k} ({v})" for k,v in bundle["missing"].items()),8,color=GREY)
    P.h("7. Root-cause investigation")
    for i in r["investigations"]:
        P.text(f"{i['id']}: {i['title']}",10,True); P.text(f"Primary observation: {i['primary_observation']}",indent=8)
        for h in i["hypotheses"]:
            P.text(f"[{h['label']}] {h['hypothesis']}",9,True,indent=8)
            P.text("Supporting: "+("; ".join(x["observation"] for x in h["supporting"]) or "none")+"\nContradicting: "+("; ".join(x["observation"] for x in h["contradicting"]) or "none")+"\nMissing: "+("; ".join(h["missing_information"]) or "none"),indent=16)
        P.text("Timeline: "+"; ".join(f"{ts(x['time_us'])} {x['text']}" for x in i["timeline"]),indent=8); P.text("Next: "+i["recommended_next_investigation"],indent=8)
    if not r["investigations"]: P.text("No investigation was triggered.")
    P.text("Label meanings: "+" ".join(f"{k}: {v}" for k,v in LABELS.items()),8,color=GREY)
    P.h("8. Parameter observations")
    if r["parameter_observations"]: P.table(["Parameter","Recorded value","Metadata","Why relevant"],[[p["name"],str(fmt(p["recorded_value"])),p["metadata"]["status"],p["relevance"]+(" Hardware inspection may be required." if p["hardware_inspection_may_be_required"] else "")] for p in r["parameter_observations"]],[1.4,1,1,4])
    else: P.text("No parameters were linked to findings.")
    P.text("No parameter value is proposed: a reliable value cannot be derived from this log. Changes need qualified engineer review.",8.5,color=GREY)
    P.h("9. Corrective actions")
    for c in r["recommendations"]: P.text(f"[{c['category']}] {c['title']} - addresses {', '.join(c['addresses'])}\nReason: {c['reason']}. Expected: {c['expected_result']}. Risk: {c['risk_or_limitation']}. Verify: {c['verification']}. Specialist inspection: {'yes' if c['specialist_inspection'] else 'no'}.",indent=8)
    if not r["recommendations"]: P.text("None generated.")
    P.h("10. Verification requirements"); P.text("\n".join("- "+v for v in sm["verification_steps"]) or "None generated.")
    P.h("11. Limitations"); P.text("\n".join(f"{m['module']}: "+"; ".join(m["limitations"]) for m in r["diagnostics"] if m["limitations"]) or "none recorded")
    P.h("12. References"); P.text("ArduPilot Copter documentation: Diagnosing some common problems using Logs (ardupilot.org/copter/docs/common-diagnosing-problems-using-logs.html). Thresholds marked heuristic are project-defined.")
    P.h("13. Overall assessment and conclusion")
    n=sm["counts"]; serious=n.get("critical",0)+n.get("high",0)
    P.text(f"The implemented rules raised {len(fs)} finding(s), {serious} of them critical or high. "+("Resolve and verify these before further flight testing." if serious else "Review each listed finding before further testing." if fs else "No rule was triggered."))
    P.text(sm["safety_statement"],9,True)
    P.h("14. Analysis engine"); P.text(f"Engine {r['engine_version']}; ruleset {r['ruleset_version']}; data contract {r['contract_version']}.\nPrepared by {AUTHOR}, {EMAIL}.")
    return P.build(pretty(generated),f"Doc ULI-{r['file']['sha256'][:8].upper()}")
def from_bundle_file(path,out,generated=None,groups=None,map_key=None):
    import datetime, os
    b=json.load(open(path)); meta=os.path.join(os.path.dirname(path),"meta.txt")
    if os.path.exists(meta): b["filename"]=open(meta).readline().strip()
    g=generated or datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d %H:%M")
    from .docx import Docx
    from .brief import make
    data=make(b,g,Docx if out.lower().endswith(".docx") else Pdf,map_key)
    with open(out,"wb") as f: f.write(data)
    return out
