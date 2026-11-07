from PIL import Image, ImageDraw, ImageFont
from pathlib import Path
import math
from functools import lru_cache
OUT=Path(__file__).resolve().parent
W,H=1200,760
FONT='C:/Windows/Fonts/malgun.ttf'
@lru_cache(None)
def font(n):return ImageFont.truetype(FONT,n)
buildings=[(-105,72,54,66,32),(47,155,68,42,36),(62,225,42,70,52),(-95,190,38,55,25)]
@lru_cache(None)
def terrain(x,y):
    if abs(x)<25:return 0
    return max(peak*max(0,1-((x-cx)/rx)**2-((y-cy)/ry)**2)**1.5 for cx,cy,rx,ry,peak in [(-135,380,115,175,112),(140,405,115,145,148),(-140,560,145,135,128)])
@lru_cache(None)
def blocked(y):
    for step in range(1,220):
        x=7+step;yy=y+step*.28;z=1.3+step*.55
        if terrain(x,yy)>z:return '산 능선'
        for bx,by,bw,bd,bh in buildings:
            if bx<=x<=bx+bw and by<=yy<=by+bd and z<bh:return '건물'
    return None
def p(x,y):return (800+x*.76,635-y*.76)
base=Image.new('RGB',(W,H),'white');d=ImageDraw.Draw(base)
def text(x,y,s,n=16,c='#20252b'):d.text((x,y),s,font=font(n),fill=c)
text(32,25,'HYUNDAI  SUN',22);text(32,59,'주변 지형 미리보기 · 수직 탑뷰',13,'#757d85')
text(946,29,'디자인 시안 · 가상 지형',13,'#757d85')
d.line((30,92,1170,92),fill='#e8ebed')
text(32,124,'위에서 내려다본 도로',22);text(32,163,'원근 없이 폭과 깊이를 비교',14,'#757d85')
text(32,227,'건물 A',17);text(32,261,'68 × 42 m',26);text(32,302,'바닥 면적 2,856 m² · 높이 36 m',13,'#757d85')
text(32,369,'산 지형',17);text(32,405,'외곽 범위 + 20 m 간격 등고선',16)
text(32,443,'높이는 등고선으로 구분',13,'#757d85');text(32,472,'도로와의 거리 · 지형의 깊이 유지',13,'#757d85')
text(32,542,'태양 고도 29° · 오른쪽에서 유입',13,'#757d85')
# All plan geometry uses the same scale; heights affect ray tests, not footprint size.
a=p(-270,650);b=p(270,-5);d.rectangle((a,b),fill='#f7f8f8')
for level in range(0,161,20):
    for cx,cy,rx,ry,peak in [(-135,380,115,175,112),(140,405,115,145,148),(-140,560,145,135,128)]:
        if level>=peak:continue
        radius=math.sqrt(1-(level/peak)**(2/3))
        pts=[]
        for deg in range(0,361,3):
            x=cx+rx*radius*math.cos(math.radians(deg))
            y=min(650,cy+ry*radius*math.sin(math.radians(deg)))
            pts.append(p(x,y))
        c=('#e6ece8','#dce5de','#d0dcd3','#c3d2c6','#b6c8ba','#a8bdad','#9db4a2','#91aa97')[min(level//20,7)]
        d.polygon(pts,fill=c)
        d.line(pts,fill='#a7b9ae',width=1)
# Cast plan shadows of building corners on the ground.
def hull(points):
    pts=sorted(set(points))
    def cross(o,a,b):return (a[0]-o[0])*(b[1]-o[1])-(a[1]-o[1])*(b[0]-o[0])
    lo=[];hi=[]
    for v in pts:
        while len(lo)>1 and cross(lo[-2],lo[-1],v)<=0:lo.pop()
        lo.append(v)
    for v in reversed(pts):
        while len(hi)>1 and cross(hi[-2],hi[-1],v)<=0:hi.pop()
        hi.append(v)
    return lo[:-1]+hi[:-1]
for x,y,bw,bd,bh in buildings:
    pts=[(x,y),(x+bw,y),(x+bw,y+bd),(x,y+bd)]
    projected=pts+[(a-bh/.55,b-bh*.28/.55) for a,b in pts]
    d.polygon([p(*v) for v in hull(projected)],fill='#e0e4e7')
a=p(-24,625);b=p(24,0);d.rectangle((a,b),fill='#e4e8eb')
for y in range(0,625,2):
    if blocked(y):
        a=p(-22,y+2);b=p(22,y);d.rectangle((a,b),fill='#b1bec7')
for y in range(0,620,24):
    for x in [-12,0,12]:d.line((p(x,y),p(x,y+11)),fill='white',width=1)
for x,y,bw,bd,bh in buildings:
    a=p(x,y+bd);b=p(x+bw,y)
    d.rounded_rectangle((a,b),radius=2,fill='#fefefe',outline='#aeb9c2',width=2)
    label='A' if bw==68 else f'{bh} m'
    text((a[0]+b[0])/2-12,(a[1]+b[1])/2-8,label,12,'#606c75')
    if bw==68:
        aa=p(x,y-10);bb=p(x+bw,y-10);d.line((aa,bb),fill='#87959f',width=1)
        text(aa[0]+8,aa[1]+4,'68 m',12,'#687780')
        text(bb[0]+9,(a[1]+b[1])/2-8,'42 m',12,'#687780')
text(990,173,'수직 탑뷰',12,'#707c84')
text(990,216,'20 m',12,'#707c84')
text(990,249,'60 m',12,'#707c84')
text(990,281,'100 m',12,'#707c84')
text(990,322,'도로 대비 높이',12,'#707c84')
# Scale bar in plan units.
d.line((p(-230,30),p(-130,30)),fill='#6b7780',width=2);q=p(-230,30);text(q[0],q[1]+5,'100 m',12,'#687780')
d.line((30,668,1170,668),fill='#e8ebed')
text(32,690,'진한 회청색 = 도로 위 지형 그늘 · 황토색 = 지나온 경로',13,'#687780')
text(32,725,'실제 데이터 미연결 / 가상 건물·산지 / 단순 차폐 판정 / 식생·구름 미반영',11,'#8a929a')
def frame(t):
    im=base.copy();dr=ImageDraw.Draw(im);cy=85+435*t;hit=blocked(round(cy))
    dr.rounded_rectangle((32,584,300,634),radius=10,fill='#f4f5f6')
    dr.text((47,598),('지형 그늘 · '+hit) if hit else '직사광 유입 구간',font=font(15),fill='#20252b')
    dr.line((p(7,0),p(7,cy)),fill='#c38b37',width=3)
    cx,yy=p(7,cy)
    dr.ellipse((cx-13,yy-13,cx+13,yy+13),outline='#c38b37',width=2)
    dr.rounded_rectangle((cx-4,yy-8,cx+4,yy+8),radius=3,fill='white',outline='#394956',width=2)
    dr.text((966,690),f'{int(cy)} / 625 m',font=font(13),fill='#757d85')
    return im
frames=[frame(i/39) for i in range(40)]
frames[13].save(OUT/'terrain-top-design.png')
small=[im.resize((900,570)).quantize(colors=64) for im in frames]
small[0].save(OUT/'terrain-top-drive.gif',save_all=True,append_images=small[1:],duration=150,optimize=True)
print('Saved top-down PNG and GIF')
