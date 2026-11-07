from PIL import Image, ImageDraw, ImageFont
from pathlib import Path
import math, base64, json

OUT = Path(__file__).resolve().parent
W,H=1200,760
FONT='C:/Windows/Fonts/malgun.ttf'
def font(n): return ImageFont.truetype(FONT,n)
buildings=[(-105,72,54,66,32),(47,155,68,42,36),(62,225,42,70,52),(-95,190,38,55,25)]
def terrain(x,y):
    if abs(x)<25: return 0
    z=0
    for cx,cy,rx,ry,peak in [(-135,380,115,175,112),(140,405,115,145,148),(-140,560,145,135,128)]:
        r=((x-cx)/rx)**2+((y-cy)/ry)**2
        z=max(z,peak*max(0,1-r)**1.5)
    return z
def blocked(y):
    for step in range(1,220):
        x=7+step; yy=y+step*.28; z=1.3+step*.55
        if terrain(x,yy)>z:return '산 능선'
        for bx,by,bw,bd,bh in buildings:
            if bx<=x<=bx+bw and by<=yy<=by+bd and z<bh:return '건물'
    return None
def render(t):
    im=Image.new('RGB',(W,H),'#ffffff'); d=ImageDraw.Draw(im)
    def text(x,y,s,n=16,c='#20252b'): d.text((x,y),s,font=font(n),fill=c)
    text(32,25,'HYUNDAI  SUN',22); text(32,59,'출발 전 · 주변 지형 미리보기',13,'#757d85')
    text(910,29,'디자인 시안 · 가상 지형',14,'#757d85')
    d.line((30,92,1170,92),fill='#e8ebed',width=1)
    text(32,124,'도로 양옆을 입체적으로',22)
    text(32,160,'폭 · 깊이 · 높이를 같은 축척으로',14,'#757d85')
    text(32,227,'건물 A',17);text(32,261,'68 × 42 m',26)
    text(32,302,'바닥 면적 2,856 m² · 높이 36 m',13,'#757d85')
    text(32,365,'산 지형',17);text(32,400,'연속된 능선과 경사면',17)
    text(32,436,'예시 산지 범위 230 × 290 m',13,'#757d85')
    text(32,462,'최대 상대 높이 148 m',13,'#757d85')
    text(32,539,'태양 고도 29° · 오른쪽에서 유입',13,'#757d85')
    d.rounded_rectangle((32,584,267,634),radius=10,fill='#f4f5f6')
    carY=85+435*t; hit=blocked(carY)
    text(47,598,('지형 그늘 · '+hit) if hit else '직사광 유입 구간',15)
    def p(x,y,z=0):return (630+x*.95+y*.4,610+x*.25-y*.58-z*.82)
    def poly(v,c,line=None):
        pts=[p(*a) for a in v];d.polygon(pts,fill=c)
        if line:d.line(pts+[pts[0]],fill=line,width=1)
    poly([(-240,-20,0),(240,-20,0),(240,660,0),(-240,660,0)],'#f7f8f8')
    # Road and light/shade: samples trace toward one directional sun in scene metres.
    poly([(-24,0,0),(24,0,0),(24,625,0),(-24,625,0)],'#e0e4e7')
    for y in range(0,625,3):
        if blocked(y):poly([(-22,y,0),(22,y,0),(22,y+3,0),(-22,y+3,0)],'#b9c3c9')
    for y in range(0,620,24):
        for x in [-12,0,12]:
            a=p(x,y);b=p(x,y+11);d.line((a,b),fill='#ffffff',width=2)
    # Terrain triangles preserve a continuous footprint, rather than isolated cone symbols.
    faces=[]
    for x in range(-240,240,20):
        for y in range(280,640,20):
            a=(x,y,terrain(x,y));b=(x+20,y,terrain(x+20,y));c=(x+20,y+20,terrain(x+20,y+20));e=(x,y+20,terrain(x,y+20))
            if max(a[2],b[2],c[2],e[2])<1:continue
            for tri in [(a,b,c),(a,c,e)]:
                avg=sum(v[2] for v in tri)/3
                shade=int(230-min(55,avg*.3)+(4 if tri[0][0]<0 else 0))
                faces.append((sum(v[1]-.35*v[0] for v in tri)/3,tri,(shade-7,shade+3,shade)))
    for _,tri,color in sorted(faces,reverse=True):poly(tri,color)
    # Buildings are extrusions of a footprint, including length along the road.
    for x,y,bw,bd,bh in sorted(buildings,key=lambda b:b[1],reverse=True):
        poly([(x,y,0),(x+bw,y,0),(x+bw,y,bh),(x,y,bh)],'#c5cbd0','#c1c8cd')
        poly([(x+bw,y,0),(x+bw,y+bd,0),(x+bw,y+bd,bh),(x+bw,y,bh)],'#d9dfe2','#c1c8cd')
        poly([(x,y,bh),(x+bw,y,bh),(x+bw,y+bd,bh),(x,y+bd,bh)],'#f2f3f4','#c1c8cd')
        if bw==68:
            q=p(x+bw/2,y+bd/2,bh);d.text((q[0]-7,q[1]-11),'A',font=font(17),fill='#515b64')
            a=p(x,y-8,0);b=p(x+bw,y-8,0);d.line((a,b),fill='#86949e',width=1)
            text((a[0]+b[0])/2-15,(a[1]+b[1])/2+4,'68 m',11,'#687780')
    # Selected lane and vehicle follow the same route coordinate system.
    route=[p(7,y,1) for y in range(0,int(carY),4)]
    if len(route)>1:d.line(route,fill='#c38b37',width=4)
    x,y=7,carY
    poly([(x-3,y-6,1),(x+3,y-6,1),(x+3,y+6,1),(x-3,y+6,1)],'#242e38')
    poly([(x-3,y-5,3),(x+3,y-5,3),(x+3,y+5,3),(x-3,y+5,3)],'#ffffff','#697780')
    cp=p(x,y,4);d.ellipse((cp[0]-13,cp[1]-13,cp[0]+13,cp[1]+13),outline='#c38b37',width=2)
    text(916,127,'지형 높이 · 과장 없음',12,'#7a838b')
    # A ground shadow length is visible on an empty section beside building A.
    text(846,638,'길게 이어지는 건물 · 실제 바닥 외곽선',12,'#757d85')
    d.line((30,668,1170,668),fill='#e8ebed')
    text(32,690,'햇빛',13,'#946523');d.line((93,702,123,702),fill='#c38b37',width=4)
    text(150,690,'도로 위 지형 그늘',13,'#6b7780');d.line((294,702,324,702),fill='#b9c3c9',width=6)
    text(740,690,f'주행 위치 {int(carY)} / 625 m',13,'#757d85')
    text(32,725,'실제 경로·건물·산 데이터 미연결 / 차량 눈높이에서 단순 차폐 판정 / 식생·구름 미반영',11,'#8a929a')
    return im

frames=[render(i/39) for i in range(40)]
frames[13].save(OUT/'terrain-design.png')
small=[im.resize((900,570)).quantize(colors=64) for im in frames]
small[0].save(OUT/'terrain-drive.gif',save_all=True,append_images=small[1:],duration=150,optimize=True)
print('PNG',OUT/'terrain-design.png')
print('GIF bytes',(OUT/'terrain-drive.gif').stat().st_size)
