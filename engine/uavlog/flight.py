"""Flight summary. Airborne time comes from the firmware land detector (EV 28 not landed, 18 landed); distance from GPS fixes while airborne."""
import math
class Flight:
    def __init__(s): s.air=[]; s.t0=None; s.seen=False; s.dist=0.0; s.prev=None; s.spd=None; s.alt=None; s.up=None; s.down=None; s.last=None; s.base=None; s.height=None
    def feed(s,n,r):
        t=r.get("TimeUS")
        if t is None: return
        if n=="CTUN" and r.get("Alt") is not None: s.last=r["Alt"]
        if n=="EV" and r.get("Id")==28:
            s.seen=True
            if s.t0 is None: s.t0=t; s.base=s.last
        elif (n=="EV" and r.get("Id")==18) or (n=="ARM" and not r.get("ArmState")): s.close(t)
        elif s.t0 is None: return
        elif n=="GPS" and r.get("I",0)==0 and (r.get("Status") or 0)>=3 and r.get("Lat") is not None and r.get("Lng") is not None:
            p=(math.radians(r["Lat"]),math.radians(r["Lng"]))
            if s.prev:
                q=s.prev; h=math.sin((p[0]-q[0])/2)**2+math.cos(p[0])*math.cos(q[0])*math.sin((p[1]-q[1])/2)**2
                s.dist+=2*6371000*math.asin(math.sqrt(h))
            s.prev=p
            if r.get("VZ") is not None:   # m/s, positive down
                s.up=max(s.up or 0,-r["VZ"]); s.down=max(s.down or 0,r["VZ"])
            if r.get("Spd") is not None: s.spd=max(s.spd or 0,r["Spd"])
        elif n=="CTUN" and r.get("Alt") is not None:
            s.alt=r["Alt"] if s.alt is None else max(s.alt,r["Alt"])
            if s.base is None: s.base=r["Alt"]
            s.height=max(s.height or 0,r["Alt"]-s.base)
    def close(s,t):
        if s.t0 is not None: s.air.append([s.t0,t]); s.t0=None; s.prev=None
    def result(s,end):
        s.close(end)
        return {"airborne_intervals_us":s.air,"airborne_s":sum(b-a for a,b in s.air)/1e6 if s.seen else None,
          "distance_m":s.dist if s.spd is not None else None,"max_ground_speed_m_s":s.spd,"max_altitude_m":s.alt,"max_height_m":s.height,"max_climb_m_s":s.up,"max_descent_m_s":s.down,
          "method":"land-detector events; GPS 1 3D fixes (haversine); CTUN.Alt"}
