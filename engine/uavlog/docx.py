"""Editable Word report (stdlib only). Reuses the PDF content flow; graphs are native Word charts."""
import io, zipfile
from xml.sax.saxutils import escape
from .report import Pdf, nice, logo, png, AUTHOR, ROLE, COMPANY, NAVY, GREY, PAL, STRIPE, TINT, RULE
NS='xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"'
OD="http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
hx=lambda c:"".join(f"{round(v*255):02X}" for v in c)
def run(t,size,bold=False,color=(0,0,0)):
    return f'<w:r><w:rPr>{"<w:b/>" if bold else ""}<w:color w:val="{hx(color)}"/><w:sz w:val="{round(size*2)}"/></w:rPr><w:t xml:space="preserve">{escape(clean(t))}</w:t></w:r>'
def clean(t): return "".join(ch for ch in str(t) if ch>=" " or ch=="\t")
def para(runs,extra="",after=40): return f'<w:p><w:pPr>{extra}<w:spacing w:after="{after}"/></w:pPr>{runs}</w:p>'
def drawing(inner,uri,w,h,n):
    return (f'<w:r><w:drawing><wp:inline><wp:extent cx="{int(w*12700)}" cy="{int(h*12700)}"/><wp:docPr id="{n}" name="g{n}"/>'
      f'<a:graphic><a:graphicData uri="{uri}">{inner}</a:graphicData></a:graphic></wp:inline></w:drawing></w:r>')
def picture(rid,w,h,n):
    return drawing(f'<pic:pic><pic:nvPicPr><pic:cNvPr id="{n}" name="logo"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="{rid}"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>'
      f'<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="{int(w*12700)}" cy="{int(h*12700)}"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>',
      "http://schemas.openxmlformats.org/drawingml/2006/picture",w,h,n)
def table(rows,widths,head=True,borders=True,size=8):
    b="single" if borders else "nil"
    x='<w:tbl><w:tblPr><w:tblW w:w="5000" w:type="pct"/><w:tblBorders>'+"".join(f'<w:{s} w:val="{b}" w:sz="4" w:color="{hx(RULE)}"/>' for s in("top","left","bottom","right","insideH","insideV"))+'</w:tblBorders></w:tblPr><w:tblGrid>'
    x+="".join(f'<w:gridCol w:w="{int(10092*v/sum(widths))}"/>' for v in widths)+'</w:tblGrid>'
    for i,r in enumerate(rows):
        h=head and i==0
        x+="<w:tr>"+('<w:trPr><w:tblHeader/></w:trPr>' if h else "")
        for cell in r:
            fill=NAVY if h else TINT if head and i%2==0 else None
            sh=f'<w:shd w:val="clear" w:fill="{hx(fill)}"/>' if fill else ""
            x+=f'<w:tc><w:tcPr>{sh}</w:tcPr>{para(run(cell,size,h,(1,1,1) if h else (0,0,0)),after=0)}</w:tc>'
        x+="</w:tr>"
    return x+"</w:tbl>"
def stripe():
    """Thin band of the logo colours under the page header."""
    w=10092//len(STRIPE); grid=f'<w:gridCol w:w="{w}"/>'*len(STRIPE)
    cells="".join(f'<w:tc><w:tcPr><w:tcW w:w="{w}" w:type="dxa"/><w:shd w:val="clear" w:fill="{hx(c)}"/></w:tcPr><w:p><w:pPr><w:spacing w:after="0" w:line="40" w:lineRule="exact"/></w:pPr></w:p></w:tc>' for c in STRIPE)
    return (f'<w:tbl><w:tblPr><w:tblW w:w="10092" w:type="dxa"/></w:tblPr><w:tblGrid>{grid}</w:tblGrid>'
            f'<w:tr><w:trPr><w:trHeight w:val="40" w:hRule="exact"/></w:trPr>{cells}</w:tr></w:tbl><w:p><w:pPr><w:spacing w:after="0"/></w:pPr></w:p>')
def solid(c): return f'<a:solidFill><a:srgbClr val="{c}"/></a:solidFill>'
def ser(i,name,x,y,color,line=True,width=12700):
    num=lambda v:f'<c:numLit><c:ptCount val="{len(v)}"/>'+"".join(f'<c:pt idx="{k}"><c:v>{a:.6g}</c:v></c:pt>' for k,a in enumerate(v) if a is not None)+'</c:numLit>'
    fill=f'<a:solidFill><a:srgbClr val="{color}"/></a:solidFill>'
    ln=f'<a:ln w="{width}">{fill}</a:ln>' if line else '<a:ln><a:noFill/></a:ln>'
    mk='<c:symbol val="none"/>' if line else f'<c:symbol val="square"/><c:size val="7"/><c:spPr>{fill}</c:spPr>'
    return (f'<c:ser><c:idx val="{i}"/><c:order val="{i}"/><c:tx><c:v>{escape(name)}</c:v></c:tx><c:spPr>{ln}</c:spPr><c:marker>{mk}</c:marker>'
            f'<c:xVal>{num(x)}</c:xVal><c:yVal>{num(y)}</c:yVal><c:smooth val="0"/></c:ser>')
def title(t): return f'<c:title><c:tx><c:rich><a:bodyPr/><a:p><a:pPr><a:defRPr sz="900" b="1"/></a:pPr><a:r><a:rPr sz="900" b="1"/><a:t>{escape(t)}</a:t></a:r></a:p></c:rich></c:tx><c:overlay val="0"/></c:title>'
def axis(i,cross,pos,t,lo,hi):
    return (f'<c:valAx><c:axId val="{i}"/><c:scaling><c:orientation val="minMax"/><c:max val="{hi:.6g}"/><c:min val="{lo:.6g}"/></c:scaling><c:delete val="0"/><c:axPos val="{pos}"/>'
            f'<c:majorGridlines><c:spPr><a:ln w="6350">{solid("E4E2EC")}</a:ln></c:spPr></c:majorGridlines>{title(t)}<c:numFmt formatCode="0.##" sourceLinked="0"/><c:tickLblPos val="low"/><c:crossAx val="{cross}"/></c:valAx>')
class Docx(Pdf):
    def __init__(s): super().__init__(); s.pages=[[]]; s.charts=[]; s.n=0
    def need(s,h): pass
    def op(s,x): pass
    def add(s,x): s.pages[-1].append(x)
    def nid(s): s.n+=1; return s.n
    def text(s,t,size=9.5,bold=False,color=(0,0,0),indent=0,gap=2.5,x=None,width=None):
        for ln in str(t).split("\n"): s.add(para(run(ln,size,bold,color),f'<w:ind w:left="{int(indent*20)}"/>' if indent else "",int(gap*12)))
    def link(s,label,url): s.add(para(f'<w:fldSimple w:instr=" HYPERLINK &quot;{escape(url)}&quot; ">{run(label,8.5,False,(0,.3,.8))}</w:fldSimple>'))
    def h(s,t,size=12): s.add(para(run(t,size,True,NAVY),f'<w:keepNext/><w:pBdr><w:bottom w:val="single" w:sz="4" w:color="{hx(NAVY)}"/></w:pBdr><w:outlineLvl w:val="0"/>',80))
    def table(s,head,rows,widths,size=8): s.add(table([head]+rows,widths,size=size)); s.add(para("",after=40))
    def image(s,x,ytop,w):
        lw,lh,_,_=logo(); s.add(para(picture("rIdLogo",w,w*lh/lw,s.nid()),'<w:jc w:val="center"/>')); return w*lh/lw
    def photo(s,jpg,w,h,labels=()):
        if not hasattr(s,"maps"): s.maps=[]
        s.maps.append(jpg); s.add(para(picture(f"rIdM{len(s.maps)-1}",w,h,s.nid())))
    def graph(s,name,series,unit,hgt=88,spans=(),xlabel="Time (s)",lim=None,colors=None):
        cols=colors or [PAL[i%len(PAL)] for i in range(len(series))]
        pts=[(a,b) for _,t,v in series for a,b in zip(t,v)]
        if not pts: return
        x0,x1,y0,y1=lim or (min(p[0] for p in pts),max(p[0] for p in pts),min(p[1] for p in pts),max(p[1] for p in pts))
        x1=x1 if x1>x0 else x0+1; y1=y1 if y1>y0 else y0+1
        if not lim: y0,y1=nice(y0,y1); x0=float(int(x0//100*100)) if x0>=0 else x0
        hide=len(series)
        def gaps(t,v):
            if lim or len(t)<=50: return t,v
            x=[]; y=[]
            for k,(a,b) in enumerate(zip(t,v)):
                if k and a-t[k-1]>20: x.append(None); y.append(None)
                x.append(a); y.append(b)
            return x,y
        xml="".join(ser(i,n,*gaps(t,v),hx(cols[i]),len(t)>1,19050) for i,(n,t,v) in enumerate(series))
        k=len(series)
        for a,b in spans:   # redraw the logged samples inside the finding interval in red
            for j,(n,t,v) in enumerate(series[:2]):
                p=[(x,y) for x,y in zip(t,v) if a<=x<=b]
                if p: xml+=ser(k,"Marked "+n,[x for x,_ in p],[y for _,y in p],hx(cols[j]),len(p)>1,38100); k+=1
        s.charts.append(f'<?xml version="1.0" encoding="UTF-8"?><c:chartSpace {NS}><c:roundedCorners val="0"/><c:chart>{title(name)}<c:autoTitleDeleted val="0"/><c:plotArea><c:layout/>'
          f'<c:scatterChart><c:scatterStyle val="lineMarker"/><c:varyColors val="0"/>{xml}<c:axId val="1"/><c:axId val="2"/></c:scatterChart>'
          f'{axis(1,2,"b",xlabel,x0,x1)}{axis(2,1,"l",unit or "unit not recorded",y0,y1)}<c:spPr>{solid("FFFFFF")}</c:spPr></c:plotArea><c:legend><c:legendPos val="b"/>'+"".join(f'<c:legendEntry><c:idx val="{j}"/><c:delete val="1"/></c:legendEntry>' for j in range(hide,k))+f'<c:overlay val="0"/></c:legend><c:plotVisOnly val="1"/><c:dispBlanksAs val="gap"/></c:chart><c:spPr>{solid("FFFFFF")}<a:ln><a:noFill/></a:ln></c:spPr>'
          f'<c:txPr><a:bodyPr/><a:p><a:pPr><a:defRPr>{solid("222222")}</a:defRPr></a:pPr><a:endParaRPr lang="en-US"/></a:p></c:txPr></c:chartSpace>')
        i=len(s.charts); s.add(para(drawing(f'<c:chart r:id="rIdC{i}"/>',"http://schemas.openxmlformats.org/drawingml/2006/chart",500,250 if lim else max(hgt*2,190),s.nid())))
    def build(s,date,docno):
        lw,lh,_,_=logo(); rule=lambda side:f'<w:pBdr><w:{side} w:val="single" w:sz="8" w:color="{hx(NAVY)}"/></w:pBdr>'
        right='<w:jc w:val="right"/>'
        left=para(run(COMPANY,11,True,NAVY),after=0)+para(run(f"UAV Log Intelligence : {AUTHOR}",8,False,GREY),after=0)
        rt=para(run("UAV Log Analysis Report",11,True,NAVY),right,0)+para(run(f"Date: {date}",8,False,GREY),right,0)
        cell=lambda w,x:f'<w:tc><w:tcPr><w:tcW w:w="{w}" w:type="dxa"/></w:tcPr>{x}</w:tc>'
        head=('<w:tbl><w:tblPr><w:tblW w:w="10092" w:type="dxa"/></w:tblPr><w:tblGrid><w:gridCol w:w="900"/><w:gridCol w:w="5192"/><w:gridCol w:w="4000"/></w:tblGrid><w:tr>'
          +cell(900,para(picture("rIdLogo",31.2*lw/lh,31.2,9999),after=0))+cell(5192,left)+cell(4000,rt)+'</w:tr></w:tbl>'+stripe())
        field='<w:fldSimple w:instr=" {} "><w:r><w:t>1</w:t></w:r></w:fldSimple>'
        foot=para(run(f"{COMPANY} | UAV Log Intelligence | Prepared By: {AUTHOR.upper()} | {ROLE} | {docno} Rev A    Page ",7,False,GREY)+field.format("PAGE")+run(" of ",7,False,GREY)+field.format("NUMPAGES"),rule("top"),0)
        brk='<w:p><w:r><w:br w:type="page"/></w:r></w:p>'
        sect=('<w:sectPr><w:headerReference w:type="default" r:id="rIdH"/><w:footerReference w:type="default" r:id="rIdF"/><w:pgSz w:w="11906" w:h="16838"/>'
              '<w:pgMar w:top="1531" w:right="907" w:bottom="1304" w:left="907" w:header="454" w:footer="454" w:gutter="0"/></w:sectPr>')
        x='<?xml version="1.0" encoding="UTF-8"?>'
        rels=lambda l:x+'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'+"".join(f'<Relationship Id="{i}" Type="{OD}{t}" Target="{g}"/>' for i,t,g in l)+'</Relationships>'
        W="application/vnd.openxmlformats-officedocument."
        types=(x+'<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Default Extension="jpg" ContentType="image/jpeg"/>'
          +"".join(f'<Override PartName="/word/{p}.xml" ContentType="{W}{t}+xml"/>' for p,t in[("document","wordprocessingml.document.main"),("styles","wordprocessingml.styles"),("header1","wordprocessingml.header"),("footer1","wordprocessingml.footer")]+[(f"charts/chart{i+1}","drawingml.chart") for i in range(len(s.charts))])+'</Types>')
        styles=f'{x}<w:styles {NS}><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Times New Roman" w:hAnsi="Times New Roman" w:cs="Times New Roman"/><w:sz w:val="19"/></w:rPr></w:rPrDefault></w:docDefaults></w:styles>'
        out=io.BytesIO()
        with zipfile.ZipFile(out,"w",zipfile.ZIP_DEFLATED) as z:
            z.writestr("[Content_Types].xml",types); z.writestr("_rels/.rels",rels([("rId1","officeDocument","word/document.xml")]))
            z.writestr("word/document.xml",f'{x}<w:document {NS}><w:body>{brk.join("".join(p) for p in s.pages)}{sect}</w:body></w:document>')
            z.writestr("word/_rels/document.xml.rels",rels([("rIdS","styles","styles.xml"),("rIdH","header","header1.xml"),("rIdF","footer","footer1.xml"),("rIdLogo","image","media/logo.png")]+[(f"rIdM{i}","image",f"media/map{i}.jpg") for i in range(len(getattr(s,"maps",[])))]+[(f"rIdC{i+1}","chart",f"charts/chart{i+1}.xml") for i in range(len(s.charts))]))
            z.writestr("word/styles.xml",styles); z.writestr("word/header1.xml",f'{x}<w:hdr {NS}>{head}</w:hdr>'); z.writestr("word/footer1.xml",f'{x}<w:ftr {NS}>{foot}</w:ftr>')
            z.writestr("word/_rels/header1.xml.rels",rels([("rIdLogo","image","media/logo.png")])); z.writestr("word/media/logo.png",png())
            for i,m in enumerate(getattr(s,"maps",[])): z.writestr(f"word/media/map{i}.jpg",m)
            for i,c in enumerate(s.charts): z.writestr(f"word/charts/chart{i+1}.xml",c)
        return out.getvalue()
