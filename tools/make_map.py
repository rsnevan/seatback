import json, struct, sys
src, out = sys.argv[1], sys.argv[2]
g = json.load(open(src, encoding='utf-8'))
W, E, S, N = -180, 180, -90, 90
def dp(pts, eps):
    if len(pts) < 3: return pts
    a, b = pts[0], pts[-1]
    dx, dy = b[0]-a[0], b[1]-a[1]; L = (dx*dx+dy*dy) ** .5 or 1e-9
    i, dmax = 0, 0
    for k in range(1, len(pts)-1):
        p = pts[k]; d = abs(dy*(p[0]-a[0]) - dx*(p[1]-a[1])) / L
        if d > dmax: i, dmax = k, d
    if dmax > eps: return dp(pts[:i+1], eps)[:-1] + dp(pts[i:], eps)
    return [a, b]
rings = []
for f in g['features']:
    geo = f['geometry']; polys = geo['coordinates'] if geo['type'] == 'MultiPolygon' else [geo['coordinates']]
    for poly in polys:
        ring = poly[0]
        xs = [p[0] for p in ring]; ys = [p[1] for p in ring]
        if max(xs) < W or min(xs) > E or max(ys) < S or min(ys) > N: continue
        pts = [(p[0], p[1]) for p in ring]; h = len(pts)//2
        r = dp(pts[:h+1], 0.05)[:-1] + dp(pts[h:], 0.05)
        if len(r) >= 4: rings.append(r)
with open(out, 'wb') as o:
    o.write(struct.pack('>i', len(rings)))
    for r in rings:
        o.write(struct.pack('>i', len(r)))
        for x, y in r: o.write(struct.pack('>hh', round(x*100), round(y*100)))
print(len(rings), 'rings', sum(map(len, rings)), 'points')
