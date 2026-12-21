"""Natural Earth populated places -> assets/places.bin: count, then per place: rank byte, lat/lon *100 shorts, UTF-8 name."""
import json, struct, sys
g = json.load(open(sys.argv[1], encoding='utf-8'))
rows = []
for f in g['features']:
    p = f['properties']; lon, lat = f['geometry']['coordinates'][:2]
    rows.append((int(p.get('scalerank', 10)), p.get('name') or p.get('nameascii'), lat, lon))
rows.sort()
with open(sys.argv[2], 'wb') as o:
    o.write(struct.pack('>i', len(rows)))
    for r, n, la, lo in rows:
        b = n.encode('utf-8'); o.write(struct.pack('>Bhh B', r, round(la*100), round(lo*100), len(b))); o.write(b)
print(len(rows), 'places')
