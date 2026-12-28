import json,sys,gzip
from shapely.geometry import shape
from shapely.ops import unary_union
g=json.load(open(sys.argv[1]))
KEEP={'Range/mtn','Plateau','Desert','Plain','Delta','Basin','Valley','Lowland','Tundra','Wetlands','Gorge','Foothills','Depression','Coast'}
P=lambda f,k:f['properties'].get(k)
out=[]
for f in g['features']:
    n=P(f,'NAME_EN') or P(f,'NAME')
    if P(f,'FEATURECLA') not in KEEP and n!='Kathiawar': continue
    if not n or n in('Punjab',): continue
    s=shape(f['geometry']).buffer(0)
    if s.is_empty: continue
    area=s.area
    s=s.simplify(0.01)
    rings=[]
    for p in (s.geoms if hasattr(s,'geoms') else [s]):
        if p.geom_type!='Polygon' or p.area<0.0004: continue
        for r in [p.exterior,*p.interiors]:
            rings.append([round(v,2) for c in list(r.coords)[:-1] for v in c[:2]])
    if rings: out.append({'name':n[0].upper()+n[1:],'rings':rings,'a':area})
out.sort(key=lambda o:o.pop('a'))   # the smallest first: a range within a plateau is the range
t=json.dumps(out,ensure_ascii=False,separators=(',',':'))
open(sys.argv[2],'w').write(t);print(len(out),len(t),len(gzip.compress(t.encode())))
print([o['name'] for o in out if any(66<r[0]<98 and 6<r[1]<37 for r in o['rings'])])
print([o['name'] for o in out if any(ord(c)>0x24f for c in o['name'])])
