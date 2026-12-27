"""Rebuild the bundled overview. Python 3, standard library only. No network at app startup."""
import concurrent.futures
import io
import json
import math
from pathlib import Path
import struct
import time
from urllib.request import urlopen
import zipfile

ROOT = Path(__file__).resolve().parents[1]
CACHE = ROOT / ".work" / "naturalearth"
ASSETS = ROOT / "app/src/main/assets"
SOURCES = ("land", "lakes", "rivers_lake_centerlines", "populated_places")
CACHE.mkdir(exist_ok=True, parents=True)
ASSETS.mkdir(exist_ok=True, parents=True)


def source(name):
    filename = f"ne_50m_{name}.zip"
    path = CACHE / filename
    category = "cultural" if name == "populated_places" else "physical"
    url = f"https://naturalearth.s3.amazonaws.com/50m_{category}/{filename}"
    for attempt in range(6):
        try:
            data = path.read_bytes() if path.exists() else urlopen(url, timeout=35).read()
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                shape = archive.read(filename[:-3]+"shp")
                fields = archive.read(filename[:-3]+"dbf")
            if not path.exists():
                path.write_bytes(data)
            return shape, fields
        except OSError:
            if attempt == 5:
                raise
            time.sleep(1+attempt)


def records(dbf):
    count, pos, size = struct.unpack_from("<IHH", dbf, 4)
    cols = []
    off = 1
    for at in range(32, pos-1, 32):
        key = dbf[at:at+11].split(b'\x00')[0].decode("ascii").upper()
        length = dbf[at+16]
        cols.append((key,off,off+length))
        off += length
    for i in range(count):
        start = pos+i*size
        yield {k:dbf[start+a:start+b].decode('utf-8',errors='replace').strip() for k,a,b in cols}


def shapes(data):
    i = 100
    while i < len(data):
        size = struct.unpack_from(">I", data, i+4)[0]*2
        raw = data[i+8:i+8+size]
        i += 8+size
        yield raw


def parts(raw):
    if struct.unpack_from("<I",raw)[0] not in (3,5):
        return
    count, n = struct.unpack_from("<II",raw,36)
    indices = (*struct.unpack_from(f"<{count}I",raw,44),n)
    for a,b in zip(indices,indices[1:]):
        pts = struct.iter_unpack("<dd",raw[44+count*4+16*a:44+count*4+16*b])
        yield [(round(1000*x),round(1000*max(-85.051,min(y,85.051)))) for x,y in pts]


def simplify(points, tolerance):
    # Iterative Douglas-Peucker in millidegrees.
    keep = {0,len(points)-1}
    stack = [(0,len(points)-1)]
    while stack:
        i,j = stack.pop()
        if j <= i+1:
            continue
        ax,ay = points[i]
        bx,by = points[j]
        dx,dy = bx-ax,by-ay
        denom = dx*dx+dy*dy
        best,k = tolerance*tolerance,None
        for m in range(i+1,j):
            x,y = points[m][0]-ax,points[m][1]-ay
            u = max(0,min(1,(x*dx+y*dy)/denom)) if denom else 0
            d = (x-u*dx)**2+(y-u*dy)**2
            if d>best:
                best,k = d,m
        if k is not None:
            keep.add(k)
            stack.extend([(i,k),(k,j)])
    return [points[i] for i in sorted(keep)]


def varint(x):
    x = 2*x if x>=0 else -2*x-1
    while x>=128:
        yield 128 | (x&127)
        x >>= 7
    yield x


def build():
    with concurrent.futures.ThreadPoolExecutor(3) as workers:
        sources = list(workers.map(source,SOURCES))
    cities = []
    for raw,row in zip(shapes(sources[3][0]),records(sources[3][1])):
        if not row['NAME']:
            continue
        lon,lat=struct.unpack_from("<dd",raw,4)
        cities.append([row.get('NAME_ZH') or row['NAME'],round(lat,5),round(lon,5),int(row["SCALERANK"]),row['NAME']])
    cities.sort(key=lambda c:c[3])
    (ASSETS/'cities.json').write_text(json.dumps(cities,ensure_ascii=False,separators=(',',':')),encoding='utf-8')
    binary=bytearray(b'LT01')
    for kind,(shp,dbf) in enumerate(sources[:3]):
        for raw,row in zip(shapes(shp),records(dbf)):
            if kind==2 and float(row.get('SCALERANK') or 0)>6:
                continue
            for pts in parts(raw):
                line=simplify(pts, 8 if kind==0 else 12)
                if len(line)<(2 if kind==2 else 4):
                    continue
                binary.extend(struct.pack(">BI",kind,len(line)))
                x0,y0=0,0
                for x,y in line:
                    binary.extend(varint(x-x0))
                    binary.extend(varint(y-y0))
                    x0,y0=x,y
    binary.append(255)
    (ASSETS/"overview.bin").write_bytes(binary)
    print(f"Overview: {len(binary):,} bytes before APK compression, {len(cities)} cities")


if __name__ == "__main__":
    build()
