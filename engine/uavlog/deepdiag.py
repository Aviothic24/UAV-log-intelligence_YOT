"""Flight-behaviour and set-up diagnostics. Every threshold here is a project heuristic (see docs/METHODOLOGY.md)
and has been exercised on synthetic logs and one real DodecaCopter log only. Findings report what was observed;
causes are listed as candidates. A value is suggested only where the recorded data or a documented option gives one."""
import math, collections
from .diag import Module

SRC="Project heuristic, not an ArduPilot threshold"
G=9.80665
FULL="Mission Planner: Config > Full Parameter List"

def adv(s,name,suggested,location,basis,first=None):
    """One parameter suggestion. 'current' is always the value recorded in the log."""
    return {"name":name,"current":s.ctx.p.get(name),"suggested":suggested,"location":location,"basis":basis,"precondition":first}

def solve(rows):
    """Least squares y = k1*u + k2*v + b for rows (u,v,y). Returns (coefficients, r2) or None."""
    n=len(rows)
    if n<3: return None
    X=[(u,v,1.0) for u,v,_ in rows]; y=[r[2] for r in rows]
    A=[[sum(a[i]*a[j] for a in X) for j in range(3)]+[sum(a[i]*t for a,t in zip(X,y))] for i in range(3)]
    for i in range(3):
        p=max(range(i,3),key=lambda r:abs(A[r][i])); A[i],A[p]=A[p],A[i]
        if abs(A[i][i])<1e-9: return None
        for r in range(3):
            if r!=i:
                f=A[r][i]/A[i][i]; A[r]=[a-f*b for a,b in zip(A[r],A[i])]
    c=[A[i][3]/A[i][i] for i in range(3)]
    mean=sum(y)/n; tot=sum((t-mean)**2 for t in y)
    res=sum((t-sum(k*x for k,x in zip(c,a)))**2 for a,t in zip(X,y))
    return (c,1-res/tot) if tot>0 else None

class Flying(Module):
    """Adds 'is the aircraft flying': armed, land detector not saying landed, throttle near hover when known."""
    VEH={"ArduCopter"}
    def __init__(s,c): super().__init__(c); s.tho=None
    def on(s,n,r,t):
        if n=="CTUN": s.tho=r.get("ThO",s.tho); return
        hover=s.ctx.p.get("MOT_THST_HOVER")
        if s.ctx.armed is False or s.ctx.airborne is False: return
        if hover and s.tho is not None and s.tho<0.7*hover: return
        s.fly(n,r,t)
    def fly(s,n,r,t): pass

class Drift(Flying):
    ID="drift.level_offset";CAT="drift";MSGS={"XKF1","ATT","CTUN"};NEED={"XKF1"}
    def __init__(s,c): super().__init__(c); s.att=None; s.v=[]
    def fly(s,n,r,t):
        if n=="ATT":
            if None not in (r.get("Roll"),r.get("Pitch"),r.get("Yaw")): s.att=(t,r["Roll"],r["Pitch"],r["Yaw"])
        elif r.get("C",0)==0 and s.att and t-s.att[0]<=5e5 and None not in (r.get("VN"),r.get("VE")):
            if s.v and t-s.v[-1][0]<9e4: return
            s.v.append((t,r["VN"],r["VE"],*s.att[1:]))
    def fin(s):
        v=s.v; fwd=[]; right=[]
        for i in range(3,len(v)-3):
            a,b=v[i-3],v[i+3]; dt=(b[0]-a[0])/1e6
            if not 0<dt<=1.5: continue
            win=v[i-3:i+4]; mean=lambda k:sum(x[k] for x in win)/len(win)
            an=(b[1]-a[1])/dt; ae=(b[2]-a[2])/dt
            _,vn,ve,roll,pitch,yaw=v[i]; h=math.radians(yaw); c,sn=math.cos(h),math.sin(h)
            fwd.append((-G*math.radians(mean(4)),vn*c+ve*sn,an*c+ae*sn))
            right.append((G*math.radians(mean(3)),-vn*sn+ve*c,-an*sn+ae*c))
        if len(fwd)<200: s.lim.append("fewer than 200 flying samples with EKF velocity: drift fit not evaluated"); return
        out={}
        for name,rows,sign in (("pitch",fwd,1),("roll",right,-1)):
            f=solve(rows)
            if not f or f[1]<0.7 or not 0.5<f[0][0]<1.5: s.lim.append(f"{name}: acceleration did not follow tilt well enough to estimate an offset"); continue
            (k,drag,bias),r2=f
            out[name]={"level_angle_deg":sign*math.degrees(bias/(G*k)),"rest_acceleration_m_s2":bias,"r2":r2}
        s.meas=out
        big={k:o for k,o in out.items() if abs(o["level_angle_deg"])>=0.5}
        if not big: return
        where=", ".join(f"{k} {o['level_angle_deg']:+.1f} deg" for k,o in big.items())
        advice=[adv(s,name,round(s.ctx.p[name]+math.radians(big[ax]["level_angle_deg"]),4),
                    "AutoTrim / Save Trim preferred; "+FULL,"estimate from this flight; apply half first and re-fly",
                    "Only if a calm-air hover on two opposite headings shows the drift turns with the aircraft")
                for ax,name in (("pitch","AHRS_TRIM_Y"),("roll","AHRS_TRIM_X")) if ax in big and s.ctx.p.get(name) is not None]
        worst=max(big.values(),key=lambda o:abs(o["level_angle_deg"]))
        f=s.F("DRIFT-LEVEL","Aircraft drifts when held at reported level","medium",v[0][0],v[-1][0],round(worst["level_angle_deg"],2),"deg",
          "tilt needed for zero horizontal acceleration >= 0.5 deg (fit R2 >= 0.7)",SRC,"XKF1","VN/VE",len(fwd),
          ["Accelerometer level calibration or AHRS_TRIM error","Steady wind"],["A single-heading flight cannot separate wind from level error","Position-hold modes hide this drift"],
          "Hover in calm air on two opposite headings before changing anything.","After correction the fitted offsets should be below 0.5 deg.",
          f"Zero horizontal acceleration needs: {where} (pitch negative = nose down, roll negative = left).",heur=True,cap="medium")
        f["parameter_advice"]=advice; s.out.append(f)

AXES=(("Roll","RLL","RDes","R",1),("Pitch","PIT","PDes","P",2),("Yaw","YAW","YDes","Y",4))

class Response(Flying):
    """Attitude excursions beyond the request and loose rate tracking."""
    ID="control.response";CAT="control";MSGS={"ATT","RATE","CTUN"};NEED={"ATT"}
    def __init__(s,c):
        super().__init__(c); s.ev={a[0]:[] for a in AXES}; s.cur={}; s.sq={a[0]:[0,0.0,0.0,None,None] for a in AXES}
    def fly(s,n,r,t):
        for axis,_,des,act,_ in AXES:
            if n=="RATE":
                if r.get(des) is None or r.get(act) is None: continue
                q=s.sq[axis]; q[0]+=1; q[1]+=r[des]**2; q[2]+=(r[act]-r[des])**2; q[3]=t if q[3] is None else q[3]; q[4]=t
            else:
                d,v=r.get("Des"+axis),r.get(axis)
                if d is None or v is None: continue
                e=(v-d+180)%360-180; c=s.cur.get(axis)
                if abs(e)>=5:
                    if c and t-c["t1"]<=5e5:
                        c["t1"]=t; c["n"]+=1
                        if abs(e)>abs(c["e"]): c.update(e=e,t=t,d=d,v=v)
                    else: c=s.cur[axis]={"t0":t,"t1":t,"n":1,"e":e,"t":t,"d":d,"v":v}; s.ev[axis].append(c)
    def lograte(s):
        m=s.ctx.p.get("LOG_BITMASK")
        if m is None or int(m)&1: return []
        return [adv(s,"LOG_BITMASK",int(m)|1,FULL,"adds fast attitude logging (bit 0), needed to judge tuning")]
    def fin(s):
        for axis,code,des,act,bit in AXES:
            tune=[adv(s,f"ATC_ANG_{code}_P","set by AutoTune","AutoTune switch (RCx_OPTION 17); Config > Extended Tuning","do not raise by hand while rate tracking is loose"),
                  adv(s,"AUTOTUNE_AXES",bit,FULL,f"tune the {axis.lower()} axis on its own","Mechanical checks passed and AltHold hover stable")]
            ev=s.ev[axis]
            if ev:
                top=max(ev,key=lambda c:abs(c["e"])); peak=abs(top["e"])
                sev="high" if axis!="Yaw" and peak>=7 and len(ev)>=2 else "medium"
                f=s.F(f"OVR-{axis}",f"{axis} overshoots or wanders from the requested angle",sev,top["t0"],top["t1"],round(peak,1),"deg",
                  "|actual - desired| >= 5 deg (largest excursion reported)",SRC,"ATT",axis,sum(c["n"] for c in ev),
                  ["Soft angle or rate loop","Wind or pilot input reversals","Thrust, balance or motor alignment problem"],["Deliberate fast commands"],
                  "Check motors, balance and vibration, then tune.","Repeat hover: peak error should stay below 5 deg.",
                  f"{len(ev)} excursion(s). Largest: demanded {top['d']:.1f} deg, actual {top['v']:.1f} deg.",heur=True,pt=top["t"],extra_msgs=("ATT",))
                f["parameter_advice"]=tune+s.lograte(); s.out.append(f)
            n,dd,ee,t0,t1=s.sq[axis]
            if n<100: continue
            rd,re_=math.sqrt(dd/n),math.sqrt(ee/n); s.meas[axis]={"rms_demand_deg_s":rd,"rms_error_deg_s":re_,"samples":n}
            if re_>=3 and re_>=0.75*rd:
                advice=[]
                p=s.ctx.p.get(f"ATC_RAT_{code}_P")
                if axis!="Yaw" and p is not None:
                    for name in (f"ATC_RAT_{code}_P",f"ATC_RAT_{code}_I"):
                        if s.ctx.p.get(name) is not None: advice.append(adv(s,name,round(s.ctx.p[name]*1.15,4),"Mission Planner: Config > Extended Tuning",
                          "a 15% test step, not a computed optimum; stop at any fast oscillation","Only if AutoTune cannot be used"))
                f=s.F(f"RTRK-{axis}",f"{axis} rate follows its target loosely","medium",t0,t1,round(re_,1),"deg/s RMS error",
                  "RMS rate error >= 3 deg/s and >= 75% of RMS demand",SRC,"RATE",f"{des}/{act}",n,
                  ["Rate gains low for this airframe","Slow motor or propeller response","Wind"],["Low logging rate exaggerates error during fast changes"],
                  "Run AutoTune after mechanical checks.","Compare RMS error with fast logging enabled.",
                  f"RMS error {re_:.1f} deg/s against RMS demand {rd:.1f} deg/s.",heur=True,extra_msgs=("RATE",))
                f["parameter_advice"]=tune+advice+s.lograte(); s.out.append(f)

class Mix(Flying):
    """Steady controller output = a steady torque the airframe needs. Works for any motor layout, including script frames."""
    ID="motor.steady_demand";CAT="motor";MSGS={"RATE","CTUN"};NEED={"RATE"}
    def __init__(s,c): super().__init__(c); s.s={k:[0,0.0] for k in ("ROut","POut","YOut")}; s.t=[None,None]
    def fly(s,n,r,t):
        for k,a in s.s.items():
            if r.get(k) is not None: a[0]+=1; a[1]+=r[k]
        s.t=[s.t[0] if s.t[0] is not None else t,t]
    def fin(s):
        s.meas={k:a[1]/a[0] for k,a in s.s.items() if a[0]}
        for k,rid,title,sev,causes,action in (
          ("YOut","YAW","Steady yaw torque needed to hold heading","medium",["Motor mount or arm twisted","Propeller mismatch between rotation directions"],"Check every motor is level and every propeller is the correct type."),
          ("POut","PITCH","Steady pitch torque needed (balance)","low",["Centre of gravity forward or aft","Front/rear thrust difference"],"Balance the aircraft at its centre."),
          ("ROut","ROLL","Steady roll torque needed (balance)","low",["Centre of gravity left or right","Left/right thrust difference"],"Balance the aircraft at its centre.")):
            n=s.s[k][0]
            if n<200 or abs(s.meas[k])<0.01: continue
            m=s.meas[k]
            side={"POut":"nose-down (tail heavy, or weak front thrust is less likely than a rear load)" if m<0 else "nose-up (nose heavy)",
                  "ROut":"left (right side heavy)" if m<0 else "right (left side heavy)","YOut":"one rotation direction"}[k]
            s.out.append(s.F(f"MIX-{rid}",title,sev,*s.t,round(100*m,2),"% of controller range","|mean output in flight| >= 1% of range",SRC,"RATE",k,n,
              causes,["Wind (roll/pitch)","No ESC telemetry: a weak motor cannot be excluded"],action,"Mean output should fall toward zero.",
              f"Mean {k} was {m:+.3f}, a steady demand toward {side}.",heur=True,cap="medium"))

class Setup(Module):
    ID="setup.safety";CAT="setup";VEH={"ArduCopter"};MSGS={"CMD","ORGN","GPS","RCIN"}
    def __init__(s,c): super().__init__(c); s.cmd={}; s.home=None; s.gps=None; s.rc={1:collections.Counter(),2:collections.Counter()}; s.t=None
    def feed(s,name,row):   # CMD records need no timestamp
        t=row.get("TimeUS"); s.n[name]+=1; s.t=t if s.t is None else s.t
        if name=="CMD" and row.get("Lat") and row.get("Lng"): s.cmd[row.get("CNum")]=(t,row["Lat"],row["Lng"])
        elif name=="ORGN" and row.get("Type")==1: s.home=(row.get("Lat"),row.get("Lng"))
        elif name=="GPS" and s.gps is None and (row.get("Status") or 0)>=3: s.gps=(row.get("Lat"),row.get("Lng"))
        elif name=="RCIN":
            for i,c in s.rc.items():
                if row.get(f"C{i}"): c[row[f"C{i}"]]+=1
    def add(s,rid,title,sev,val,unit,crit,msg,field,expl,action,advice,causes):
        f=s.F(rid,title,sev,s.t or 0,None,val,unit,crit,SRC,msg,field,1,causes,["May be deliberate: confirm with the operator"],action,
          "Confirm the value on the ground before flight.",expl,direct=True,heur=True)
        f["parameter_advice"]=advice; s.out.append(f)
    def fin(s):
        p=s.ctx.p; home=s.home or s.gps
        if home and s.cmd:
            dist=lambda a,b:111195*math.hypot(a-home[0],(b-home[1])*math.cos(math.radians(home[0])))
            far=max(dist(a,b) for _,a,b in s.cmd.values()); s.meas["farthest_mission_item_m"]=far
            if far>1000:
                advice=[adv(s,"FENCE_ENABLE",1,"Mission Planner: Config > GeoFence","set radius and height for the site")] if p.get("FENCE_ENABLE")==0 else []
                s.add("SET-MISSION","Stored mission is far from this flying site","high",round(far/1000,1),"km","mission item more than 1 km from home","CMD","Lat/Lng",
                  "A mission item is stored far from home. Selecting Auto would fly toward it.","Plan tab: clear the mission, write it, and read it back.",advice,["Old mission from another site"])
        off=[n for n in ("BATT_FS_LOW_ACT","BATT_FS_CRT_ACT") if p.get(n)==0]
        if off:
            where="Mission Planner: Setup > Mandatory Hardware > FailSafe, or Full Parameter List"
            vals={"BATT_FS_LOW_ACT":(2,"2 = RTL","Check the stored mission and RTL altitude first"),"BATT_FS_CRT_ACT":(1,"1 = Land",None)}
            s.add("SET-BATTFS","Battery failsafe takes no action","high",0,"action code","BATT_FS_*_ACT = 0","PARM",off[0],
              ", ".join(off)+" = 0: a low battery will only warn.","Set the actions and check voltage limits against the battery data sheet.",
              [adv(s,n,vals[n][0],where,vals[n][1],vals[n][2]) for n in off],["Failsafe not configured"])
        near=[]
        for i,c in s.rc.items():
            trim,dz=p.get(f"RC{i}_TRIM"),p.get(f"RC{i}_DZ")
            if not c or trim is None or not dz: continue
            rest,count=c.most_common(1)[0]
            if count>=0.2*sum(c.values()) and dz/2<=abs(rest-trim)<=100: near.append((i,rest,trim,dz))
        if near:
            s.add("SET-RCTRIM","Stick rest position is near the edge of the dead zone","low",near[0][1]-near[0][2],"us","|most common value - trim| >= half the dead zone",
              "RCIN","C1/C2","; ".join(f"RC{i} rests at {r} us, trim {t:.0f}, dead zone {d:.0f}" for i,r,t,d in near),"Repeat radio calibration.",
              [adv(s,f"RC{i}_TRIM",r,"Mission Planner: Setup > Mandatory Hardware > Radio Calibration","measured rest value") for i,r,_,_ in near],["Calibration drift"])
        if p.get("EK3_SRC1_POSZ")==3:
            s.add("SET-HGTSRC","EKF uses GPS for height","low",3,"source code","EK3_SRC1_POSZ = 3 (default is 1, barometer)","PARM","EK3_SRC1_POSZ",
              "GPS height is usually noisier than the barometer for low hover.","Use the barometer unless GPS height was chosen on purpose.",
              [adv(s,"EK3_SRC1_POSZ",1,FULL,"1 = barometer; reboot after change")],["Non-default configuration"])

DEEP=[Drift,Response,Mix,Setup]
