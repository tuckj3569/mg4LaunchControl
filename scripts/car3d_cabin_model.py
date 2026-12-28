"""Blender script: the MG4's cabin, right-hand drive. Our own work, traced over photos of the car from one viewpoint.

    blender --background --factory-startup --python scripts/car3d_cabin_model.py -- [out.blend] [render.png] [samples]

Axes: X the car's left, Y back, Z up, metres. The driver sits at -X (the picture's right).
Shapes are given as they look in the 1376 x 768 reference photo, (u, v) pixels, with a depth ahead of the eye.
Named parts: steering_wheel, vent_1..vent_4, screen_centre, screen_driver, seat_left, seat_right.
"""
import math
import sys

import bmesh
import bpy
from mathutils import Vector

W, H = 1376, 768
F = 820.0               # focal length, pixels (80 degrees across)
U0, V0 = 694.0, 220.0   # where the eye looks: the middle, the horizon
EYE = Vector((0, .52, 1.36))
WALL = .78              # the doors' inner faces


def at(u, v, d):
    """The point seen at pixel (u, v), d metres ahead."""
    return Vector((-(u - U0) * d / F, EYE.y - d, EYE.z - (v - V0) * d / F))


def on_wall(u, v, x=WALL):
    """The point seen at (u, v) on the door plane x metres off the middle."""
    return at(u, v, x * F / max(abs(u - U0), 1))


# ── Materials ──

def linear(c):
    return tuple((v / 255) ** 2.2 for v in c)


MATERIALS = {  # sRGB, roughness, metal, grain
    "dash_top": ((74, 78, 85), .52, 0, .25), "door": ((40, 44, 50), .55, 0, .3), "dash": ((52, 56, 63), .50, 0, .25), "lower": ((33, 36, 41), .60, 0, .3),
    "gloss": ((8, 9, 12), .12, 0, 0), "satin": ((120, 127, 138), .32, .85, 0), "chrome": ((190, 197, 208), .18, 1, 0),
    "leather": ((46, 49, 55), .40, 0, .5), "pad": ((58, 62, 70), .46, 0, .4), "cloth": ((44, 46, 52), .85, 0, .8),
    "carpet": ((14, 15, 18), .95, 0, .8), "screen": ((3, 4, 7), .08, 0, 0), "pillar": ((86, 91, 100), .70, 0, .5),
}


def material(name):
    m = bpy.data.materials.get("CAB_" + name)
    if m:
        return m
    colour, rough, metal, grain = MATERIALS[name]
    m = bpy.data.materials.new("CAB_" + name)
    m.use_nodes = True
    nodes, links = m.node_tree.nodes, m.node_tree.links
    p = nodes["Principled BSDF"]
    p.inputs["Base Color"].default_value = (*linear(colour), 1)
    p.inputs["Roughness"].default_value = rough
    p.inputs["Metallic"].default_value = metal
    if grain:
        noise, bump, where = nodes.new("ShaderNodeTexNoise"), nodes.new("ShaderNodeBump"), nodes.new("ShaderNodeNewGeometry")
        noise.inputs["Scale"].default_value = 450
        bump.inputs["Strength"].default_value, bump.inputs["Distance"].default_value = grain, .0016
        links.new(where.outputs["Position"], noise.inputs["Vector"])
        links.new(noise.outputs["Fac"], bump.inputs["Height"])
        links.new(bump.outputs["Normal"], p.inputs["Normal"])
    return m


# ── Shapes ──

def add(name, bm, mat, bevel=0.0, soft=0):
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    mesh = bpy.data.meshes.new(name)
    bm.to_mesh(mesh)
    bm.free()
    mesh.materials.append(material(mat))
    for p in mesh.polygons:
        p.use_smooth = True
    o = bpy.data.objects.new(name, mesh)
    bpy.context.scene.collection.objects.link(o)
    if bevel:
        b = o.modifiers.new("round", "BEVEL")
        b.width, b.segments, b.limit_method, b.angle_limit = bevel, 5, "ANGLE", math.radians(35)
        b.harden_normals = False
    if soft:
        s = o.modifiers.new("soft", "SUBSURF")
        s.levels = s.render_levels = soft
    if bevel:
        o.modifiers.new("n", "WEIGHTED_NORMAL").keep_sharp = True
    return o


def prism(name, front, back, mat, bevel=.008, soft=0):
    """A solid between two outlines of as many points."""
    bm = bmesh.new()
    a = [bm.verts.new(p) for p in front]
    b = [bm.verts.new(p) for p in back]
    n = len(a)
    bm.faces.new(a)
    bm.faces.new(list(reversed(b)))
    for i in range(n):
        bm.faces.new((a[i], b[i], b[(i + 1) % n], a[(i + 1) % n]))
    return add(name, bm, mat, bevel, soft)


def plate(name, outline, d, thick, mat, bevel=.008):
    """An outline of pixels, facing the eye at depth d."""
    return prism(name, [at(u, v, d) for u, v in outline], [at(u, v, d + thick) for u, v in outline], mat, bevel)


def rect(name, u0, v0, u1, v1, d, thick, mat, bevel=.008):
    return plate(name, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)], d, thick, mat, bevel)


def slab(name, points, down, mat, bevel=.012):
    """(u, v, d) corners of a surface, given thickness along [down]."""
    top = [at(*p) for p in points]
    return prism(name, top, [p + Vector(down) for p in top], mat, bevel)


def wall(name, outline, x, side, thick, mat, bevel=.012):
    """A shape on a door: pixels on the plane x metres off the middle, its thickness outwards. side +1 the picture's left."""
    front = []
    for u, v in outline:
        p = on_wall(u if side > 0 else 2 * U0 - u, v, x)
        front.append(p)
    return prism(name, front, [p + Vector((side * thick, 0, 0)) for p in front], mat, bevel)


def smooth_line(points, closed=False, each=8):
    """Catmull-Rom through the points."""
    n = len(points)
    out = []
    for i in range(n if closed else n - 1):
        p0 = points[(i - 1) % n] if closed or i else points[0]
        p1, p2 = points[i], points[(i + 1) % n]
        p3 = points[(i + 2) % n] if closed or i + 2 < n else points[-1]
        for j in range(each):
            t = j / each
            out.append(.5 * ((2 * p1) + (p2 - p0) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (3 * p1 - p0 - 3 * p2 + p3) * t ** 3))
    if not closed:
        out.append(points[-1])
    return out


def tube(name, points, radius, mat, closed=False, sides=16):
    curve = bpy.data.curves.new(name, "CURVE")
    curve.dimensions, curve.bevel_depth, curve.bevel_resolution, curve.use_fill_caps = "3D", radius, sides // 4, True
    s = curve.splines.new("POLY")
    pts = smooth_line(points, closed)
    s.points.add(len(pts) - 1)
    for i, p in enumerate(pts):
        s.points[i].co = (*p, 1)
    s.use_cyclic_u = closed
    o = bpy.data.objects.new(name, curve)
    o.data.materials.append(material(mat))
    bpy.context.scene.collection.objects.link(o)
    return o


def line(name, pixels, d, px, mat, closed=False):
    """A round bar traced in pixels, px thick on the picture."""
    return tube(name, [at(u, v, d) for u, v in pixels], px / 2 * d / F, mat, closed)


def group(name, objects):
    """The objects under one named parent."""
    root = bpy.data.objects.new(name, None)
    bpy.context.scene.collection.objects.link(root)
    for o in objects:
        o.parent = root


# ── The dashboard ──

def dashboard():
    lip = [at(u, v, d) for u, v, d in ((228, 356, 1.24), (270, 355, 1.19), (470, 353, 1.17), (697, 353, 1.17), (920, 353, 1.17),
                                       (1120, 354, 1.19), (1168, 356, 1.24))]
    mid = [at(u, v, d) for u, v, d in ((240, 312, 1.34), (300, 305, 1.34), (480, 298, 1.36), (697, 296, 1.36), (915, 298, 1.36),
                                       (1095, 305, 1.34), (1155, 312, 1.34))]
    back = [at(u, v, d) for u, v, d in ((292, 270, 1.62), (355, 254, 1.75), (495, 246, 1.85), (697, 244, 1.90), (900, 246, 1.85),
                                        (1040, 254, 1.75), (1103, 270, 1.62))]
    rows = [smooth_line(r) for r in (back, mid, lip)]
    rows.append([p + Vector((0, -.008, -.026)) for p in rows[2]])   # the lip rolls under
    rows.append([p + Vector((0, -.09, -.030)) for p in rows[2]])
    bm = bmesh.new()
    grid = [[bm.verts.new(p) for p in r] for r in rows]
    for a, b in zip(grid, grid[1:]):
        for i in range(len(a) - 1):
            bm.faces.new((a[i], a[i + 1], b[i + 1], b[i]))
    add("dash_top", bm, "dash_top", soft=1)

    # The black band of the vents and the two thin bright lines in it
    plate("band", [(230, 358), (1166, 358), (1160, 401), (240, 401)], 1.22, .05, "gloss", .006)
    for u0, u1 in ((244, 592), (806, 880), (1122, 1160)):
        line("blade", [(u0, 371), ((u0 + u1) / 2, 370.5), (u1, 371)], 1.205, 2.6, "chrome")
    line("sill_line", [(242, 399), (500, 398), (697, 398), (900, 398), (1155, 399)], 1.205, 3.5, "satin")
    # Under it: the soft face, leaving the middle to the console
    plate("face_left", [(236, 402), (604, 402), (604, 520), (262, 524), (240, 490)], 1.21, .10, "dash", .022)
    plate("face_mid", [(598, 402), (800, 402), (796, 446), (602, 446)], 1.24, .06, "lower", .008)
    plate("face_right", [(792, 402), (1162, 402), (1150, 468), (1100, 500), (800, 500)], 1.23, .08, "dash", .020)
    plate("glovebox", [(270, 424), (568, 424), (574, 436), (570, 512), (282, 514), (268, 500)], 1.202, .03, "lower", .012)
    line("glovebox_gap", [(280, 421), (420, 420), (560, 421)], 1.188, 2.5, "gloss")
    # Behind everything low
    rect("firewall", 150, 380, 1250, 800, 1.62, .05, "carpet", .001)


def vents():
    for name, u0, u1, v0, v1 in (("vent_1", 1124, 1166, 360, 396), ("vent_2", 702, 798, 360, 387), ("vent_3", 596, 696, 360, 387),
                                 ("vent_4", 244, 342, 364, 392)):
        parts = [rect(name + "_box", u0, v0, u1, v1, 1.198, .03, "gloss", .006)]
        for v in (v0 + 7, v0 + 14, v0 + 21):
            parts.append(line("slat", [(u0 + 5, v), ((u0 + u1) / 2, v), (u1 - 5, v)], 1.192, 2.4, "lower"))
        for u in range(int(u0) + 18, int(u1) - 8, 18):
            parts.append(line("fin", [(u, v0 + 4), (u, (v0 + v1) / 2), (u, v1 - 4)], 1.196, 2.0, "lower"))
        parts.append(rect("tab", (u0 + u1) / 2 - 9, v0 + 10, (u0 + u1) / 2 + 9, v0 + 17, 1.182, .012, "satin", .002))
        group(name, parts)


def screens():
    parts = [rect("centre_case", 603, 252, 791, 340, 1.14, .022, "gloss", .006),
             rect("centre_glass", 609, 258, 785, 334, 1.137, .004, "screen", .001),
             rect("keys", 606, 340, 788, 353, 1.145, .03, "satin", .004)]
    for u in (640, 668, 697, 726, 754):
        parts.append(rect("key", u - 7, 344, u + 7, 349, 1.143, .003, "gloss", .001))
    group("screen_centre", parts)
    group("screen_driver", [
        plate("driver_case", [(886, 275), (893, 270), (1016, 270), (1021, 276), (1019, 342), (1012, 346), (892, 346), (885, 340)],
              1.20, .025, "gloss", .006),
        rect("driver_glass", 893, 277, 1012, 338, 1.197, .004, "screen", .001)])


def steering():
    depth = lambda v: 1.10 - (v - 240) / 260 * .11   # its top leans away
    ring = lambda pts: [at(u, v, depth(v)) for u, v in pts]
    rim = [(985, 251), (1038, 259), (1080, 285), (1104, 326), (1116, 371), (1108, 420), (1082, 462), (1048, 485), (985, 489),
           (922, 485), (888, 462), (862, 420), (854, 371), (866, 326), (890, 285), (932, 259)]
    parts = [tube("rim", ring(rim), 11.5 * 1.04 / F, "leather", closed=True, sides=24)]
    hub = [(921, 362), (932, 346), (958, 340), (1012, 340), (1038, 346), (1049, 362), (1047, 400), (1022, 432), (1004, 441),
           (966, 441), (948, 432), (923, 400)]
    parts.append(plate("hub", hub, 1.015, .06, "pad", .022))
    for side, outline in ((0, [(857, 358), (928, 351), (928, 399), (885, 397), (862, 388)]),
                          (1, [(1042, 351), (1113, 358), (1108, 388), (1085, 397), (1042, 399)])):
        parts.append(plate("spoke", outline, 1.035, .03, "leather", .010))
        u = 874 if not side else 1064
        parts.append(rect("switches", u, 361, u + 33, 390, 1.028, .01, "satin", .005))
        for v in (368, 383):
            parts.append(rect("button", u + 7, v - 4, u + 26, v + 4, 1.024, .006, "gloss", .002))
    parts.append(plate("lower_spoke", [(964, 436), (1008, 436), (998, 484), (974, 484)], 1.02, .025, "leather", .008))
    parts.append(rect("clasp", 981, 474, 991, 500, .975, .01, "chrome", .002))
    # The badge: an eight-sided ring with its two letters
    ring8 = [(985 + 17 * math.cos(math.pi / 8 + i * math.pi / 4), 383 + 17 * math.sin(math.pi / 8 + i * math.pi / 4)) for i in range(8)]
    for i in range(8):
        parts.append(tube("badge", [at(*ring8[i], 1.008), at(*ring8[(i + 1) % 8], 1.008)], .0020, "chrome", sides=8))
    for a, b in (((977, 390), (978, 377)), ((978, 377), (985, 385)), ((985, 385), (992, 377)), ((992, 377), (993, 390))):
        parts.append(tube("badge_m", [at(*a, 1.004), at(*b, 1.004)], .0018, "chrome", sides=8))
    group("steering_wheel", parts)
    for u0, u1, v in ((875, 835, 356), (1095, 1140, 356)):
        tube("stalk", [at(u0, v + 6, 1.12), at(u1, v, 1.10)], 7 * 1.1 / F, "gloss")


def console():
    # The shelf with the two cup holders, coming out from under the vents
    slab("shelf", [(614, 444, 1.22), (780, 444, 1.22), (792, 505, 1.02), (602, 505, 1.02)], (0, 0, -.035), "pad", .014)
    slab("shelf_front", [(602, 504, 1.02), (792, 504, 1.02), (778, 526, 1.03), (616, 526, 1.03)], (0, -.05, 0), "satin", .012)
    for u in (662, 727):
        for name, r, mat, lift in (("cup_ring", 27, "satin", .006), ("cup", 21, "gloss", .009)):
            pts = [(u + r * math.cos(a), 480 + r * .40 * math.sin(a)) for a in (2 * math.pi * i / 32 for i in range(32))]
            top = []
            for pu, pv in pts:
                # on the shelf's slope
                t = (pv - 444) / 61
                top.append(at(pu, pv, 1.22 - .20 * t) + Vector((0, 0, lift)))
            prism(name, top, [p - Vector((0, 0, .012)) for p in top], mat, .002)
    # The open bay under it
    plate("bay", [(620, 526), (774, 526), (768, 622), (626, 622)], 1.20, .03, "carpet", .006)
    for u0, u1 in ((606, 630), (764, 788)):
        plate("bay_side", [(u0, 505), (u1, 505), (u1, 640), (u0, 640)], 1.06, .14, "lower", .016)
    rect("socket", 716, 562, 737, 582, 1.19, .01, "gloss", .003)
    slab("armrest", [(628, 614, .92), (766, 614, .92), (786, 718, .66), (608, 718, .66)], (0, 0, -.09), "pad", .045)


def doors():
    for side in (1, -1):
        wall("door", [(-70, 368), (60, 338), (232, 292), (238, 560), (206, 650), (96, 800), (-70, 800)], WALL, side, .06, "door", .02)
        wall("door_sill", [(-70, 362), (60, 334), (232, 290), (232, 312), (60, 362), (-70, 398)], WALL - .025, side, .03, "dash_top", .012)
        # The scoop with the handle
        wall("scoop", [(150, 384), (196, 362), (221, 362), (219, 398), (156, 424)], WALL - .010, side, .02, "gloss", .008)
        wall("handle", [(161, 398), (203, 382), (210, 395), (168, 413)], WALL - .040, side, .02, "satin", .008)
        for j in range(3):
            wall("lock", [(208, 368 + j * 9), (217, 366 + j * 9), (217, 372 + j * 9), (208, 374 + j * 9)], WALL - .024, side, .008,
                 "chrome", .001)
        # The grab handle curving into the armrest
        u = (lambda p: p) if side > 0 else (lambda p: 2 * U0 - p)
        pts = [on_wall(u(a), b, x) for a, b, x in ((224, 424, .76), (204, 432, .715), (196, 470, .70), (188, 515, .70),
                                                    (160, 540, .71), (110, 570, .72), (40, 615, .73))]
        tube("grab", pts, .020, "satin")
        wall("armrest_pad", [(20, 590), (150, 512), (206, 506), (204, 540), (70, 640), (0, 690)], WALL - .065, side, .065, "pad", .025)
        wall("bin", [(150, 575), (232, 548), (228, 640), (180, 700), (120, 716)], WALL - .030, side, .03, "lower", .016)
        wall("bin_mouth", [(160, 590), (224, 568), (220, 630), (176, 676), (138, 686)], WALL - .034, side, .006, "carpet", .006)
        if side < 0:
            wall("switch_plate", [(96, 556), (160, 522), (182, 528), (118, 574)], WALL - .082, side, .016, "gloss", .004)
            for a, b in ((118, 552), (138, 541), (158, 532)):
                wall("switch", [(a - 8, b + 2), (a + 6, b - 5), (a + 12, b - 1), (a - 2, b + 7)], WALL - .090, side, .008, "satin", .002)


def pillars():
    m = lambda p: 2 * U0 - p
    for flip in (lambda p: p, m):
        # A pillar: down into the dashboard's corner
        pts = [(108, -60, .86), (196, -60, .90), (268, 150, 1.20), (318, 228, 1.45), (356, 252, 1.70), (292, 272, 1.62), (246, 290, 1.38),
               (232, 296, 1.36), (206, 180, 1.12)]
        front = [at(flip(u), v, d) for u, v, d in pts]
        prism("a_pillar", front, [p + (p - EYE).normalized() * .05 for p in front], "pillar", .022)
        # The small front window's frame
        tube("frame", [at(flip(u), v, d) for u, v, d in ((112, -60, .86), (150, 45, .93), (176, 130, 1.05), (192, 170, 1.12), (182, 250, 1.12),
                                                          (176, 312, 1.12))], .020, "pillar")
        tube("frame_low", [at(flip(u), v, d) for u, v, d in ((176, 312, 1.12), (204, 303, 1.22), (236, 292, 1.36))], .014, "gloss")
    line("screen_foot", [(330, 256), (420, 246), (697, 241), (975, 246), (1062, 256)], 1.86, 6, "gloss")


def floor():
    z = .33
    prism("floor", [Vector((x, y, z)) for x, y in ((-.8, -1.15), (.8, -1.15), (.8, .3), (-.8, .3))],
          [Vector((x, y, z - .04)) for x, y in ((-.8, -1.15), (.8, -1.15), (.8, .3), (-.8, .3))], "carpet", .004)
    # The tunnel's sides
    for u0, u1 in ((566, 606), (788, 830)):
        plate("tunnel", [(u0 + 8, 505), (u1, 505), (u1 + 6, 720), (u0 - 6, 720)], 1.30, .06, "lower", .02)
    # Brake, then the accelerator, standing
    plate("brake", [(886, 558), (940, 556), (944, 590), (936, 598), (890, 598), (882, 590)], 1.24, .025, "satin", .006)
    plate("accelerator", [(972, 546), (994, 546), (998, 602), (970, 602)], 1.26, .025, "satin", .006)
    for u0, u1, v0, v1 in ((901, 920, 505, 558), (974, 990, 505, 548)):
        rect("pedal_arm", u0, v0, u1, v1, 1.29, .02, "gloss", .006)
    for v in (567, 578, 589):
        line("grip", [(890, v), (913, v - 1), (937, v)], 1.232, 3, "gloss")


def seats():
    for name, u0, u1 in (("seat_right", 846, 1122), ("seat_left", 272, 552)):
        parts = [slab("seat", [(u0 + 46, 700, .90), (u1 - 46, 700, .90), (u1 - 30, 800, .66), (u0 + 30, 800, .66)], (0, 0, -.1),
                      "cloth", .04)]
        for a, b in ((u0, u0 + 58), (u1 - 58, u1)):
            parts.append(slab("bolster", [(a + 12, 686, .88), (b - 12, 686, .88), (b, 800, .62), (a, 800, .62)], (0, 0, -.12),
                              "leather", .045))
        group(name, parts)


# ── Light and the picture ──

def area(name, where, to, watts, size, colour=(1, 1, 1)):
    light = bpy.data.lights.new(name, "AREA")
    light.energy, light.color, light.shape, light.size, light.size_y = watts, colour, "RECTANGLE", size[0], size[1]
    o = bpy.data.objects.new(name, light)
    bpy.context.scene.collection.objects.link(o)
    o.location = where
    o.rotation_euler = (Vector(to) - Vector(where)).to_track_quat("-Z", "Y").to_euler()
    o.visible_camera = False


def studio():
    scene = bpy.context.scene
    world = scene.world = bpy.data.worlds.new("w")
    world.use_nodes = True
    n, links = world.node_tree.nodes, world.node_tree.links
    out, seen, lit, mix, path = (n["World Output"], n["Background"], n.new("ShaderNodeBackground"), n.new("ShaderNodeMixShader"),
                                 n.new("ShaderNodeLightPath"))
    seen.inputs["Color"].default_value = (*linear((11, 14, 19)), 1)
    lit.inputs["Color"].default_value = (.05, .062, .085, 1)
    links.new(path.outputs["Is Camera Ray"], mix.inputs["Fac"])
    links.new(lit.outputs["Background"], mix.inputs[1])
    links.new(seen.outputs["Background"], mix.inputs[2])
    links.new(mix.outputs["Shader"], out.inputs["Surface"])
    # Daylight's place: through the windscreen and the side glass, cool and soft
    area("windscreen", (0, -1.75, 2.05), (0, -.65, .9), 26, (2.2, .9), (.80, .87, 1))
    area("roof", (0, -.15, 2.0), (0, -.55, .7), 7, (1.0, .7), (.88, .92, 1))
    for s in (-1, 1):
        area("side", (s * 1.05, -.55, 1.75), (s * .2, -.75, .8), 6, (.9, .35), (.75, .84, 1))
    area("fill", (0, .75, 1.55), (0, -.8, .7), 3, (.7, .4))


def render(path, samples):
    scene = bpy.context.scene
    cam = bpy.data.cameras.new("eye")
    cam.sensor_fit, cam.sensor_width, cam.lens, cam.clip_start = "HORIZONTAL", 36, F * 36 / W, .02
    cam.shift_x, cam.shift_y = (W / 2 - U0) / W, (V0 - H / 2) / W
    eye = bpy.data.objects.new("eye", cam)
    scene.collection.objects.link(eye)
    scene.camera = eye
    eye.location, eye.rotation_euler = EYE, (math.radians(90), 0, math.pi)
    scene.render.engine = "CYCLES"
    prefs = bpy.context.preferences.addons["cycles"].preferences
    for kind in ("OPTIX", "CUDA", "HIP", "ONEAPI"):
        try:
            prefs.compute_device_type = kind
            prefs.get_devices()
            cards = [d for d in prefs.devices if d.type == kind]
        except TypeError:
            continue
        if cards:
            for d in prefs.devices:
                d.use = d.type == kind
            scene.cycles.device = "GPU"
            break
    print("DEVICE", scene.cycles.device)
    scene.cycles.samples, scene.cycles.use_denoising = samples, True
    scene.view_settings.view_transform = "Standard"
    scene.render.resolution_x, scene.render.resolution_y = 1920, 1072
    scene.render.filepath = path
    bpy.ops.render.render(write_still=True)


def main():
    args = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    bpy.ops.wm.read_factory_settings(use_empty=True)
    for part in (dashboard, vents, screens, steering, console, doors, pillars, floor, seats, studio):
        part()
    if len(args) > 0:
        bpy.ops.wm.save_as_mainfile(filepath=args[0])
    if len(args) > 1:
        render(args[1], int(args[2]) if len(args) > 2 else 128)


if __name__ == "__main__":
    main()
