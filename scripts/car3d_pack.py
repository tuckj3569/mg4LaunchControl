"""Pack the 3D car (mg4_car.glb) for the app: app/src/main/assets/showroom/car3d.bin (read by showroom/Car3dModel.kt).

    python scripts/car3d_pack.py path/to/mg4_car.glb

Only what the app draws is kept: 16 bytes a vertex and 16-bit indices, the palette's colours in the vertices, no texture.
The parts are found by their names, so a better model with the same parts only needs packing again.

File, little endian: "MG4C", version, the header's length, the header (JSON, padded to 4), the vertices, the indices.
Vertex: position 3 x int16 in units of header.unit from its part's pivot, 2 spare bytes, normal 3 x int8, 1 spare byte,
colour 3 x uint8 (sRGB), gloss uint8. Axes as in glTF: x the car's left, y up, z the front; metres.
"""
from __future__ import annotations

import json
import math
import struct
import sys
import zlib
from array import array
from pathlib import Path

import car3d_styles

VERSION = 1
UNIT = 1 / 12000  # metres: 0.08 mm, up to 2.7 m from the pivot
OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/showroom/car3d.bin"

# Palette cells (16 x 16) that are treated specially
ROOF_CELL = 14
GLOSS = {7: 255, 6: 150, 14: 200, 4: 200, 29: 40, 16: 25, 25: 90, 24: 190, 9: 190, 17: 190, 28: 210, 26: 60, 3: 40, 18: 60, 35: 230}
GLOSS_DEFAULT = 90
# The paint of the source model: these triangles take the driver's own
MATERIALS = {
    "MG4_Body_Paint": "paint", "MG4_Parts_Atlas": "parts", "MG4_Front_Lens": "front_lens", "MG4_Rear_Lens": "rear_lens",
    "MG4_Headlight": "headlight", "MG4_Daytime_Light": "daytime", "MG4_Tail_Light": "tail", "MG4_Brake_Light": "brake",
    "MG4_Indicator": "indicator",
}
LIGHTS = ("headlight", "daytime", "tail", "brake", "indicator")
SPLIT_SPOILER_X = 0.066  # the block in the middle of the spoiler stays black whatever the roof


class Glb:
    def __init__(self, path: Path):
        raw = path.read_bytes()
        if raw[:4] != b"glTF":
            raise ValueError(f"{path} is not a GLB file")
        n = struct.unpack_from("<I", raw, 12)[0]
        self.json = json.loads(raw[20:20 + n])
        self.bin = raw[28 + n:]

    def view(self, i: int) -> bytes:
        v = self.json["bufferViews"][i]
        at = v.get("byteOffset", 0)
        return self.bin[at:at + v["byteLength"]]

    def values(self, i: int):
        a = self.json["accessors"][i]
        out = array({5126: "f", 5125: "I", 5123: "H"}[a["componentType"]])
        width = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}[a["type"]]
        start = a.get("byteOffset", 0)
        out.frombytes(self.view(a["bufferView"])[start:start + a["count"] * width * out.itemsize])
        return out


def read_png(png: bytes):
    """(width, height, bytes a pixel, rows) of an 8-bit RGB or RGBA picture."""
    w, h, depth, kind = struct.unpack(">IIBB", png[16:26])
    if depth != 8 or kind not in (2, 6):
        raise ValueError(f"Palette picture: expected 8-bit RGB, got depth {depth}, type {kind}")
    at, data = 8, b""
    while at < len(png):
        size, tag = struct.unpack(">I4s", png[at:at + 8])
        if tag == b"IDAT":
            data += png[at + 8:at + 8 + size]
        at += 12 + size
    bpp = 3 if kind == 2 else 4
    stride, raw, rows, up = w * bpp, zlib.decompress(data), [], bytearray(w * bpp)
    for y in range(h):
        f = raw[y * (stride + 1)]
        line = bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        if f == 1:
            for x in range(bpp, stride):
                line[x] = (line[x] + line[x - bpp]) & 255
        elif f == 2:
            for x in range(stride):
                line[x] = (line[x] + up[x]) & 255
        elif f == 3:
            for x in range(stride):
                line[x] = (line[x] + ((line[x - bpp] if x >= bpp else 0) + up[x]) // 2) & 255
        elif f == 4:
            for x in range(stride):
                a, b, c = (line[x - bpp] if x >= bpp else 0), up[x], (up[x - bpp] if x >= bpp else 0)
                p = a + b - c
                da, db, dc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if da <= db and da <= dc else b if db <= dc else c)) & 255
        rows.append(line)
        up = line
    return w, h, bpp, rows


def palette(glb: Glb):
    w, h, bpp, rows = read_png(glb.view(glb.json["images"][0]["bufferView"]))

    def colour(cell: int):
        row, col = divmod(cell, 16)
        x = int((col + 0.5) * w / 16) * bpp
        return tuple(rows[h - 1 - int((row + 0.5) * h / 16)][x:x + 3])
    return [colour(c) for c in range(256)]


def cell_of(u: float, v: float) -> int:
    return round((1 - v) * 16 - 0.5) * 16 + round(u * 16 - 0.5)


def glows(tris, origin):
    """Where a light glows: one spot per corner of the car, with its size and the way it faces."""
    spots = {}
    # A small lamp in the middle of the car has one, not a half on each side
    middle = max(abs(p[0] + origin[0]) for tri in tris for p, _ in tri) < 0.15
    for tri in tris:
        (a, b, c) = (v[0] for v in tri)
        e, f = [q - p for p, q in zip(a, b)], [q - p for p, q in zip(a, c)]
        n = (e[1] * f[2] - e[2] * f[1], e[2] * f[0] - e[0] * f[2], e[0] * f[1] - e[1] * f[0])
        area = math.hypot(*n)
        mid = [(p + q + r) / 3 for p, q, r in zip(a, b, c)]
        spots.setdefault((middle or mid[0] + origin[0] > 0, mid[2] + origin[2] > 0), []).append((area, mid, n))
    out = []
    for (left, front), some in sorted(spots.items()):
        total = sum(s[0] for s in some)
        if total <= 0:
            continue
        at = [sum(s[0] * s[1][i] for s in some) / total for i in range(3)]
        spread = [math.sqrt(sum(s[0] * (s[1][i] - at[i]) ** 2 for s in some) / total) for i in range(3)]
        out.append({"at": [round(c, 4) for c in at], "size": [round(c, 4) for c in spread], "front": front})
    return out


def pack(glb: Glb):
    colours = palette(glb)
    nodes = glb.json["nodes"]
    parent = {child: i for i, node in enumerate(nodes) for child in node.get("children", [])}
    names = [node["name"] for node in nodes]
    kinds = [MATERIALS[m["name"]] for m in glb.json["materials"]]
    vertices, indices, parts, triangles = bytearray(), array("H"), [], 0

    def write(name, above, at, groups, origin, only=None):
        nonlocal triangles
        part = {"name": name, "parent": above, "at": at, "draws": []}
        if only:
            part["only"] = only
        parts.append(part)
        lit = [tri for kind in LIGHTS for tri, _ in groups.get(kind, [])]
        if lit:
            part["glows"] = glows(lit, origin)
        for use, tris in groups.items():
            # A vertex number is 16-bit: a big group goes in several draws
            seen, first_index, first_vertex = {}, len(indices), len(vertices) // 16

            def close():
                if len(indices) > first_index:
                    part["draws"].append({"use": use, "vertex": first_vertex, "index": first_index, "count": len(indices) - first_index})

            for tri, cell in tris:
                if len(seen) > 65532:
                    close()
                    seen, first_index, first_vertex = {}, len(indices), len(vertices) // 16
                # A palette cell, or a colour and gloss of its own
                rgb, gloss = (cell[:3], cell[3]) if isinstance(cell, tuple) else (colours[cell], GLOSS.get(cell, GLOSS_DEFAULT))
                if use in LIGHTS:
                    rgb = (0, 0, 0)
                for p, n in tri:
                    q = [round(c / UNIT) for c in p]
                    if max(map(abs, q)) > 32767:
                        raise ValueError(f"{name} is too far from its pivot: {list(p)}")
                    length = math.hypot(*n) or 1
                    v = struct.pack("<3hh3bB4B", *q, 0, *(max(-127, min(127, round(c / length * 127))) for c in n), 0, *rgb, gloss)
                    at_ = seen.get(v)
                    if at_ is None:
                        at_ = seen[v] = len(seen)
                        vertices.extend(v)
                    indices.append(at_)
                triangles += 1
            close()

    # Parents first, so that the app can place each part from the ones before it
    order, origins, waiting = [], {}, [i for i in range(len(nodes)) if i not in parent]
    while waiting:
        i = waiting.pop(0)
        order.append(i)
        base = origins[parent[i]] if i in parent else (0, 0, 0)
        origins[i] = [a + b for a, b in zip(base, nodes[i].get("translation", (0, 0, 0)))]
        waiting += nodes[i].get("children", [])

    for i in order:
        node = nodes[i]
        name, above = names[i], names[parent[i]] if i in parent else None
        at = node.get("translation", [0, 0, 0])
        if "mesh" not in node:
            parts.append({"name": name, "parent": above, "at": at, "draws": []})
            continue
        groups = {}
        for prim in glb.json["meshes"][node["mesh"]]["primitives"]:
            kind = kinds[prim["material"]]
            pos, nrm, uv = (glb.values(prim["attributes"][a]) for a in ("POSITION", "NORMAL", "TEXCOORD_0"))
            idx = glb.values(prim["indices"])
            for t in range(0, len(idx), 3):
                cell = cell_of(uv[2 * idx[t]], uv[2 * idx[t] + 1])
                tri = [(pos[3 * j:3 * j + 3], nrm[3 * j:3 * j + 3]) for j in idx[t:t + 3]]
                use = kind
                if kind == "parts" and name == "body" and cell == ROOF_CELL and any(abs(p[0]) > SPLIT_SPOILER_X or p[2] > -1.4 for p, _ in tri):
                    use = "roof"
                groups.setdefault(use, []).append((tri, cell))
        # What the driver chooses is in parts of its own, on this one
        groups, extra = car3d_styles.split(name, groups)
        write(name, above, at, groups, origins[i])
        for own, only, some in extra:
            write(own, name, [0, 0, 0], some, origins[i], only)
    return {"unit": UNIT, "vertices": len(vertices) // 16, "indices": len(indices), "triangles": triangles, "parts": parts}, vertices, indices


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    header, vertices, indices = pack(Glb(Path(sys.argv[1])))
    text = json.dumps(header, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 4)
    if sys.byteorder != "little":
        indices.byteswap()
    data = struct.pack("<4sII", b"MG4C", VERSION, len(text)) + text + bytes(vertices) + indices.tobytes()
    out = Path(sys.argv[2]) if len(sys.argv) > 2 else OUT
    out.write_bytes(data)
    draws = sum(len(p["draws"]) for p in header["parts"])
    print(f"{out.name}: {len(data):,} bytes ({len(zlib.compress(data, 9)):,} in the APK), {header['triangles']:,} triangles, "
          f"{header['vertices']:,} vertices, {draws} draws, {len(header['parts'])} parts")


if __name__ == "__main__":
    main()
