"""Blender script: pack what the X-ray car has inside (xrayMG4.blend) for the app: app/src/main/assets/showroom/car3d_xray.bin.

    blender --background xrayMG4.blend --python scripts/car3d_xray_pack.py [-- out.bin]

The body, wheels and lamps are not in it: the app draws those of car3d.bin as a shell. Same file as car3d_pack.py's (read by
showroom/Car3dModel.kt), except that a vertex's first spare bytes are how far along its path it is, in units of FLOW metres:
what runs in the cables and the order the cells fill in. The blend file is only read.
"""
from __future__ import annotations

import json
import math
import struct
import sys
import zlib
from array import array
from pathlib import Path

import bpy

UNIT = 1 / 12000
FLOW = 8.0  # metres for the whole range of the spare bytes
OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/showroom/car3d_xray.bin"

# Material: what the app draws it as, its colour (linear), its gloss
MATERIALS = {
    "XRay_Aluminium": ("metal", (.56, .60, .66), 150), "XRay_Steel": ("metal", (.42, .46, .52), 190),
    "XRay_Frame": ("metal", (.30, .36, .45), 130), "XRay_Disc": ("metal", (.50, .52, .56), 190),
    "XRay_Gear": ("metal", (.62, .60, .55), 200), "XRay_Dark": ("solid", (.045, .055, .075), 120),
    "XRay_Rubber": ("solid", (.02, .02, .022), 40), "XRay_Spring": ("solid", (.75, .72, .10), 150),
    "XRay_Cable": ("solid", (.95, .24, .02), 120), "XRay_Housing": ("housing", (.45, .72, 1.0), 0),
    "XRay_Body_frame": ("frame", (.35, .85, .95), 0), "XRay_Cell": ("cell", (.03, .16, .18), 120),
    "XRay_Drive_cable": ("drive", (.60, .12, .01), 120), "XRay_Drive_shaft": ("drive", (.36, .40, .46), 190),
    "XRay_Winding": ("winding", (.80, .32, .10), 180), "XRay_Magnet": ("winding", (.10, .30, .75), 160),
    "XRay_Accessory_cable": ("solid", (.95, .24, .02), 120),
    "XRay_Coolant_cold": ("cold", (.02, .16, .50), 150), "XRay_Coolant_warm": ("warm", (.35, .05, .28), 150),
}
# Fine parts, thinned: what they keep
THIN = {"xray_motor_windings": .40, "xray_motor_ribs": .5, "xray_rear_spring": .55, "xray_front_spring": .55, "xray_disc": .7}
# The charging cables were made one after the other: mains to charger, two for fast charging, charger to battery
CHARGING = ("ac", "dc", "dc", "ac")
WHEELS = ("front_left", "front_right", "rear_left", "rear_right")


def app_axes(v):
    """Blender's x left, y back, z up to the app's x left, y up, z front."""
    return (v[0], v[2], -v[1])


def pivot(name):
    return bpy.data.objects[name].matrix_world.translation.copy()


def part_of(name):
    """The part it moves with."""
    for w in WHEELS:
        if name in (f"xray_disc_{w}", f"xray_wheel_power_{w.removeprefix('rear_')}"):
            return w
    if name.startswith("xray_shaft_") or name == "xray_gear_axle":
        return "xray_axle"
    if name in ("xray_motor_rotor", "xray_motor_magnets", "xray_gear_motor"):
        return "xray_rotor"
    if name == "xray_gear_middle":
        return "xray_middle"
    return "xray_inside"


def pieces(mesh):
    """Which separate piece each vertex belongs to, numbered in the order they were made."""
    parent = list(range(len(mesh.vertices)))

    def root(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i
    for e in mesh.edges:
        a, b = root(e.vertices[0]), root(e.vertices[1])
        if a != b:
            parent[max(a, b)] = min(a, b)
    # A tube's seam is doubled and its sides are joined by its rows: every piece is one tube
    order = {}
    return [order.setdefault(root(i), len(order)) for i in range(len(parent))]


def main():
    out = Path(sys.argv[sys.argv.index("--") + 1]) if "--" in sys.argv else OUT
    scene = bpy.context.scene
    scene.frame_set(0)
    for o in scene.objects:
        ratio = next((r for n, r in THIN.items() if o.name.startswith(n)), None)
        if ratio and o.type == "MESH":
            m = o.modifiers.new("thin", "DECIMATE")
            m.ratio = ratio
    graph = bpy.context.evaluated_depsgraph_get()

    body = pivot("suspension")
    pivots = {"suspension": body, "xray_inside": body, "xray_axle": pivot("xray_gear_axle"), "xray_rotor": pivot("xray_motor_rotor"),
              "xray_middle": pivot("xray_gear_middle"), **{w: pivot(w) for w in WHEELS}}
    parents = {n: None if n in WHEELS or n == "suspension" else "suspension" for n in pivots}
    groups = {n: {} for n in pivots}
    triangles = 0
    for o in scene.objects:
        if o.type != "MESH" or not o.name.startswith("xray_"):
            continue
        part = part_of(o.name)
        at = pivots[part]
        e = o.evaluated_get(graph)
        mesh = e.to_mesh()
        mesh.calc_loop_triangles()
        turn = e.matrix_world.to_3x3().inverted().transposed()
        flow = mesh.attributes.get("flow")
        normals = mesh.corner_normals
        piece = pieces(mesh) if o.name == "xray_cables_charging" else None
        if piece and max(piece) + 1 != len(CHARGING):
            raise ValueError(f"{o.name}: {max(piece) + 1} cables, expected {len(CHARGING)}")
        for t in mesh.loop_triangles:
            use, colour, gloss = MATERIALS[mesh.materials[t.material_index].name]
            if piece:
                use = CHARGING[piece[t.vertices[0]]]
            rgb = [round(math.sqrt(c) * 255) for c in colour]
            tri = []
            for vi, li in zip(t.vertices, t.loops):
                p = app_axes(e.matrix_world @ mesh.vertices[vi].co - at)
                n = app_axes((turn @ normals[li].vector).normalized())
                f = flow.data[vi].value if flow else 0.0
                q = [round(c / UNIT) for c in p]
                if max(map(abs, q)) > 32767 or not 0 <= f < FLOW:
                    raise ValueError(f"{o.name}: out of range, {p}, {f}")
                tri.append(struct.pack("<4h3bB4B", *q, round(f / FLOW * 32767), *(max(-127, min(127, round(c * 127))) for c in n), 0, *rgb, gloss))
            groups[part].setdefault(use, []).append(tri)
            triangles += 1
        e.to_mesh_clear()

    vertices, indices, parts = bytearray(), array("H"), []
    for name in sorted(pivots, key=lambda n: (parents[n] is not None, n)):
        up = pivots[parents[name]] if parents[name] else None
        at = pivots[name] - up if up else pivots[name]
        draws = []
        for use, tris in sorted(groups[name].items()):
            seen, first_index, first_vertex = {}, len(indices), len(vertices) // 16

            def close():
                if len(indices) > first_index:
                    draws.append({"use": use, "vertex": first_vertex, "index": first_index, "count": len(indices) - first_index})
            for tri in tris:
                if len(seen) > 65532:
                    close()
                    seen, first_index, first_vertex = {}, len(indices), len(vertices) // 16
                for v in tri:
                    n = seen.get(v)
                    if n is None:
                        n = seen[v] = len(seen)
                        vertices.extend(v)
                    indices.append(n)
            close()
        parts.append({"name": name, "parent": parents[name], "at": [round(c, 5) for c in app_axes(at)], "draws": draws})
    header = {"unit": UNIT, "vertices": len(vertices) // 16, "indices": len(indices), "triangles": triangles, "parts": parts}
    text = json.dumps(header, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 4)
    if sys.byteorder != "little":
        indices.byteswap()
    data = struct.pack("<4sII", b"MG4C", 1, len(text)) + text + bytes(vertices) + indices.tobytes()
    out.write_bytes(data)
    print(f"PACKED {out.name}: {len(data):,} bytes ({len(zlib.compress(data, 9)):,} in the APK), {triangles:,} triangles, "
          f"{header['vertices']:,} vertices, {sum(len(p['draws']) for p in parts)} draws")
    print("PARTS", [(p["name"], p["parent"], p["at"], [d["use"] for d in p["draws"]]) for p in parts])


main()
