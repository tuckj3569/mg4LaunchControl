"""What the driver can choose on the 3D car and the source model has not: MG's other wheels, and the roof without its double spoiler.

Used by car3d_pack.py. Each choice is a part of its own with an "only" word (a wheel's id, "spoiler", "lip"): the app draws the parts
of what is chosen. The wheels are drawn after the app's own flat pictures of MG's four (steel16, aero17, lux18, xp18), which were in
the app until its 2D car went; xp18 is the one the source model wears. Axes as in glTF: x the car's left, y up, z the front; metres.
"""
from __future__ import annotations

import math

WHEELS = ("front_left", "front_right", "rear_left", "rear_right")
# Palette cells of the source wheel's rim: what is left is the tyre and the brake disc
RIM_CELLS = (25, 24, 17)
SILVER, DARK_SILVER = (222, 226, 231, 215), (150, 154, 160, 190)
PLATE, PETAL, HOLE, TYRE = (40, 42, 45, 120), (66, 69, 73, 110), (3, 3, 3, 25), (3, 3, 3, 25)
STEEL, STEEL_DARK, STEEL_FIN = (52, 54, 57, 110), (30, 31, 33, 90), (74, 77, 81, 130)


# ── Shapes ──

def normal(a, b, c):
    e, f = [q - p for p, q in zip(a, b)], [q - p for p, q in zip(a, c)]
    n = (e[1] * f[2] - e[2] * f[1], e[2] * f[0] - e[0] * f[2], e[0] * f[1] - e[1] * f[0])
    size = math.hypot(*n) or 1
    return tuple(v / size for v in n)


def ears(poly):
    """Triangles of a simple polygon given anticlockwise."""
    def cross(a, b, c):
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
    left, out = list(range(len(poly))), []
    while len(left) > 3:
        for k in range(len(left)):
            i, j, m = left[k - 1], left[k], left[(k + 1) % len(left)]
            a, b, c = poly[i], poly[j], poly[m]
            if cross(a, b, c) <= 1e-12:
                continue
            if any(cross(a, b, poly[o]) >= 0 and cross(b, c, poly[o]) >= 0 and cross(c, a, poly[o]) >= 0 for o in left if o not in (i, j, m)):
                continue
            out.append((i, j, m))
            left.pop(k)
            break
        else:
            raise ValueError("a shape that crosses itself")
    return out + [tuple(left)]


class Wheel:
    """A wheel cover seen from outside: u to the right, v up, in pixels of the picture it is drawn after; d towards the eye, metres."""
    def __init__(self, scale):
        self.scale, self.tris = scale, []

    def add(self, points, colour, normals=None):
        n = normals or [normal(*points)] * 3
        self.tris.append(([(p, q) for p, q in zip(points, n)], colour))

    def turned(self, p, k):
        a = -2 * math.pi * k / 5
        x, y = p[0] * self.scale, p[1] * self.scale
        return x * math.cos(a) - y * math.sin(a), x * math.sin(a) + y * math.cos(a)

    def plate(self, poly, d, colour, side=None, down=0.0, bevel=0.0):
        """[poly] five times round, at [d]; with sides going [down] behind it, wider by [bevel] at their foot."""
        if sum(a[0] * b[1] - a[1] * b[0] for a, b in zip(poly, poly[1:] + poly[:1])) < 0:
            poly = poly[::-1]
        for k in range(5):
            top = [(*self.turned(p, k), d) for p in poly]
            for t in ears([p[:2] for p in top]):
                self.add([top[i] for i in t], colour)
            if side:
                self.walls(top, d - down, side, bevel)

    def walls(self, top, foot, colour, bevel):
        n = len(top)
        low = []
        for i in range(n):
            a, b, c = top[i - 1], top[i], top[(i + 1) % n]
            ox, oy = 0.0, 0.0
            for p, q in ((a, b), (b, c)):
                size = math.hypot(q[0] - p[0], q[1] - p[1]) or 1
                ox += (q[1] - p[1]) / size
                oy -= (q[0] - p[0]) / size
            size = math.hypot(ox, oy) or 1
            low.append((b[0] + ox / size * bevel, b[1] + oy / size * bevel, foot))
        for i in range(n):
            j = (i + 1) % n
            self.add([top[i], low[i], low[j]], colour)
            self.add([top[i], low[j], top[j]], colour)

    def frame(self, outer, inner, d, colour, side, down, into):
        """A flat frame between two outlines with as many corners, its outer sides [down] and its inner ones [into] the wheel."""
        for k in range(5):
            o = [(*self.turned(p, k), d) for p in outer]
            i = [(*self.turned(p, k), d) for p in inner]
            if sum(a[0] * b[1] - a[1] * b[0] for a, b in zip(o, o[1:] + o[:1])) < 0:
                o, i = o[::-1], i[::-1]
            n = len(o)
            for a in range(n):
                b = (a + 1) % n
                self.add([o[a], o[b], i[b]], colour)
                self.add([o[a], i[b], i[a]], colour)
            self.walls(o, d - down, side, 0.002)
            self.walls(i[::-1], d - into, side, 0.003)

    def turn(self, profile, colour, steps=60):
        """A profile (radius, d), from the inside out, turned round the axle, smooth."""
        ring = []
        for i, (r, d) in enumerate(profile):
            a, b = profile[max(i - 1, 0)], profile[min(i + 1, len(profile) - 1)]
            dr, dd = b[0] - a[0], b[1] - a[1]
            size = math.hypot(dr, dd) or 1
            ring.append((r, d, -dd / size, dr / size))
        def at(i, s):
            r, d, nr, nd = ring[i]
            c, t = math.cos(2 * math.pi * s / steps), math.sin(2 * math.pi * s / steps)
            return (r * c, r * t, d), (nr * c, nr * t, nd)
        for s in range(steps):
            for i in range(len(ring) - 1):
                a, b, c, e = at(i, s), at(i + 1, s), at(i + 1, s + 1), at(i, s + 1)
                self.add([a[0], b[0], c[0]], colour, [a[1], b[1], c[1]])
                if ring[i][0] > 1e-6:
                    self.add([a[0], c[0], e[0]], colour, [a[1], c[1], e[1]])

    def on(self, right_side):
        """As seen on that side of the car: turned round to it, never mirrored, as the same part is on both."""
        s = -1 if right_side else 1
        def put(v):
            return v[2] * s, v[1], -v[0] * s
        return [([(put(p), put(n)) for p, n in tri], colour) for tri, colour in self.tris]


# Outlines read off the pictures (centre of the wheel 0, 0; the cover's edge at 296, the Luxury's at 302)
BAR = [(-144, 239), (-129, 252), (30, 63), (17, 52)]
OPENING = [(-124, 247), (-84, 272), (-30, 268), (18, 233), (-4, 195), (-32, 142), (-62, 172)]
PETAL_SHAPE = [(46, 233), (91, 200), (108, 153), (101, 115), (78, 89), (41, 86), (18, 115), (11, 160), (21, 205)]
FIN = [(-26, 280), (60, 270), (128, 252), (184, 229), (121, 153), (104, 190), (84, 216), (46, 246)]
SLITS = [[(74, 222), (78, 222), (92, 262), (88, 263)], [(118, 190), (121, 187), (136, 240), (132, 241)]]
FRAME_OUT = [(-64, 283), (64, 283), (67, 108), (33, 48), (-33, 48), (-67, 108)]
FRAME_IN = [(-44, 263), (44, 263), (46, 113), (6, 62), (-6, 62), (-46, 113)]


def covered(radius, plate, petal, bar, fin, ring, tyre_from):
    """MG's bladed cover: five thin bars, five leaves and five fins on a dark plate."""
    w = Wheel(radius / 296)
    w.turn([(0, .096), (radius * .55, .099), (radius * .9, .107), (radius * .975, .109)], plate)
    w.plate(OPENING, .1085, HOLE)
    w.plate(PETAL_SHAPE, .1080, petal, side=plate, down=.006, bevel=.002)
    w.plate(FIN, .1170, fin, side=plate, down=.010, bevel=.003)
    for s in SLITS:
        w.plate(s, .1176, plate)
    w.plate(BAR, .1175, bar, side=plate, down=.014, bevel=.002)
    w.turn([(radius * .955, .104), (radius * .968, .1185), (radius * .99, .1205), (radius * 1.01, .118)], ring)
    # The tyre comes in to the rim's edge
    w.turn([(radius * 1.005, .110), (radius * 1.012, .1165), (tyre_from * .985, .1235), (tyre_from, .1215)], TYRE)
    cap(w, bar)
    return w


def cap(w, colour):
    w.turn([(0, .1125), (.017, .1125)], PLATE, 24)
    w.turn([(.017, .1130), (.0195, .1140), (.024, .1130), (.026, .097)], colour, 24)


def luxury(radius):
    """The 18 inch wheel of the Luxury: five silver frames meeting at the hub, black between them."""
    w = Wheel(radius / 302)
    w.turn([(0, .092), (radius * .97, .098)], HOLE)
    w.frame(FRAME_OUT, FRAME_IN, .1160, SILVER, DARK_SILVER, .014, .020)
    w.turn([(0, .1150), (.034, .1150), (.041, .1140), (.043, .100)], SILVER, 40)
    w.turn([(radius * .960, .100), (radius * .972, .1185), (radius * .988, .1210), (radius * 1.005, .1185)], SILVER)
    w.turn([(radius * 1.003, .112), (.268, .1205), (.276, .1225)], TYRE)
    w.turn([(0, .1165), (.017, .1165)], PLATE, 24)
    w.turn([(.017, .1170), (.0195, .1178), (.024, .1170), (.026, .112)], DARK_SILVER, 24)
    return w


def wheels():
    return {
        "steel16": covered(.240, STEEL_DARK, STEEL, STEEL_FIN, STEEL_FIN, STEEL, .280),
        "aero17": covered(.257, PLATE, PETAL, SILVER, SILVER, SILVER, .276),
        "lux18": luxury(.261),
    }


# ── The roof without the double spoiler ──

def pieces(tris):
    """Triangles that touch, together."""
    up = {}
    def find(x):
        while up.setdefault(x, x) != x:
            up[x] = up[up[x]]
            x = up[x]
        return x
    def key(p):
        return tuple(round(c * 20000) for c in p)
    for tri, *_ in tris:
        a, b, c = (find(key(p)) for p, _ in tri)
        up[a] = b
        up[find(c)] = find(b)
    out = {}
    for t in tris:
        out.setdefault(find(key(t[0][0][0])), []).append(t)
    return list(out.values())


def in_spoiler(piece):
    """The two wings, the block and the slope between them, and what is under them: high up, behind the roof."""
    points = [p for tri, *_ in piece for p, _ in tri]
    low, high = min(p[2] for p in points), max(p[2] for p in points)
    top = max(p[1] for p in points)
    return low < -1.70 and high < -1.42 and 1.434 < top < 1.53 and low > -1.89 and len(piece) > 90


def height(tris, x, z):
    """The highest point of [tris] over x, z."""
    best = None
    for tri, *_ in tris:
        a, b, c = (p for p, _ in tri)
        den = (b[2] - c[2]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[2] - c[2])
        if abs(den) < 1e-12:
            continue
        u = ((b[2] - c[2]) * (x - c[0]) + (c[0] - b[0]) * (z - c[2])) / den
        v = ((c[2] - a[2]) * (x - c[0]) + (a[0] - c[0]) * (z - c[2])) / den
        if u < -1e-6 or v < -1e-6 or u + v > 1 + 1e-6:
            continue
        y = u * a[1] + v * b[1] + (1 - u - v) * c[1]
        best = y if best is None else max(best, y)
    return best


LIP_X, LIP_COLUMNS, LIP_ROWS = .655, 44, 8
LIP_START = .945  # it leaves the roof between its painted sides, narrower than it ends
LIP_LAMP = .11   # half the width of the third brake light in its edge


def lip(rest):
    """The plain end of the roof over the rear window: its own triangles, those of the third brake light in it and what closes the window's top."""
    near = [t for t in rest if any(p[1] > 1.15 and p[2] < -1.3 for p, _ in t[0])]
    rows, foot, measured = [], [], []
    for i in range(LIP_COLUMNS + 1):
        x = LIP_X * (2 * i / LIP_COLUMNS - 1)
        # Where the roof stops at this x, and how it slopes there
        z0 = -1.415
        y0 = height(near, x * LIP_START, z0)
        while True:
            y = height(near, x * LIP_START, z0 - .005)
            if y is None or y0 - y > .012 or z0 < -1.47:
                break
            z0, y0 = z0 - .005, y
        slope = (height(near, x * LIP_START, z0 + .04) - y0) / .04
        z1 = -1.715 + .055 * (x / LIP_X) ** 2
        # The window's top edge is not everywhere under it: its slope carried on
        glass, z = height(near, x, z1), z1
        while glass is None:
            z -= .01
            glass = height(near, x, z)
        measured.append((z0, slope, glass + .62 * (z1 - z)))
    for i in range(LIP_COLUMNS + 1):
        x = LIP_X * (2 * i / LIP_COLUMNS - 1)
        # Small dents of the source mesh left out: the middle one of five
        some = measured[max(i - 2, 0):i + 3] if 2 <= i <= LIP_COLUMNS - 2 else [measured[i]]
        z0, slope, glass = (sorted(m[k] for m in some)[len(some) // 2] for k in range(3))
        y0 = height(near, x * LIP_START, z0)
        z1 = -1.715 + .055 * (x / LIP_X) ** 2
        y1 = glass + .024
        run = z0 - z1
        column = []
        for j in range(LIP_ROWS + 1):
            t = j / LIP_ROWS
            h = (2 * t ** 3 - 3 * t ** 2 + 1) * y0 + (t ** 3 - 2 * t ** 2 + t) * -slope * run + (3 * t ** 2 - 2 * t ** 3) * y1 + (t ** 3 - t ** 2) * -.42 * run
            column.append((x * (LIP_START + (1 - LIP_START) * min(1, 1.6 * t)), h, z0 - run * t))
        rows.append(column)
        foot.append((x, glass - .004, z1 + .006))
    out = []
    grid = [[None] * (LIP_ROWS + 1) for _ in rows]
    for i in range(len(rows)):
        for j in range(LIP_ROWS + 1):
            a, b = rows[max(i - 1, 0)][j], rows[min(i + 1, len(rows) - 1)][j]
            c, d = rows[i][max(j - 1, 0)], rows[i][min(j + 1, LIP_ROWS)]
            n = normal((0, 0, 0), [q - p for p, q in zip(a, b)], [q - p for p, q in zip(d, c)])
            grid[i][j] = tuple(-v for v in n) if n[1] < 0 else n
    def quad(a, b, c, d):
        # Facing the way its normals do
        for tri in ([a, b, c], [a, c, d]):
            facing = sum(x * y for x, y in zip(normal(*(v[0] for v in tri)), tri[0][1]))
            out.append(tri if facing >= 0 else [tri[0], tri[2], tri[1]])
    for i in range(len(rows) - 1):
        for j in range(LIP_ROWS):
            quad(*((rows[p][q], grid[p][q]) for p, q in ((i, j), (i, j + 1), (i + 1, j + 1), (i + 1, j))))
        back = (0, .25, -.968)
        quad((rows[i][-1], back), (foot[i], back), (foot[i + 1], back), (rows[i + 1][-1], back))
    # Its two ends, down to the pillars
    for i, s in ((0, -1), (len(rows) - 1, 1)):
        for j in range(LIP_ROWS):
            a, b = rows[i][j], rows[i][j + 1]
            low = [(p[0] + s * .010 * q / LIP_ROWS, p[1] - .006 - .030 * q / LIP_ROWS, p[2]) for p, q in ((a, j), (b, j + 1))]
            side = (s * .95, .3, 0)
            quad((a, side), (b, side), (low[1], side), (low[0], side))
    # The notch in the window's top edge, where the spoiler's lamp was
    notch, up = [], (0, .84, -.54)
    for k in range(4):
        (ax, ay, az), (bx, by, bz) = ((x, height(near, x, -1.78) + .0012, -1.78) for x in (.12 * (2 * q / 4 - 1) for q in (k, k + 1)))
        d, c = ((px, py + .62 * .09, pz + .09) for px, py, pz in ((ax, ay, az), (bx, by, bz)))
        a, b = (ax, ay, az), (bx, by, bz)
        notch += [[(a, up), (b, up), (c, up)], [(a, up), (c, up), (d, up)]]
    lamp = []
    def on_edge(x, share):
        k = (x / LIP_X + 1) / 2 * LIP_COLUMNS
        i = min(int(k), LIP_COLUMNS - 1)
        a, b = ([p + (q - p) * share for p, q in zip(rows[n][-1], foot[n])] for n in (i, i + 1))
        p = [u + (v - u) * (k - i) for u, v in zip(a, b)]
        return p[0], p[1] + .0005, p[2] - .002
    face = (0, .1, -.995)
    for k in range(12):
        x0, x1 = (LIP_LAMP * (2 * q / 12 - 1) for q in (k, k + 1))
        a, b, c, d = on_edge(x0, .22), on_edge(x0, .68), on_edge(x1, .68), on_edge(x1, .22)
        lamp += [[(a, face), (b, face), (c, face)], [(a, face), (c, face), (d, face)]]
    return out, lamp, notch


# ── For the packer ──

def split(name, groups):
    """([groups] left in the part, the parts of its own choices: (name, only, groups)) of one of the source model's parts."""
    if name in WHEELS:
        tyre = {"parts": [t for t in groups["parts"] if t[1] not in RIM_CELLS]}
        rim = [t for t in groups["parts"] if t[1] in RIM_CELLS]
        extra = [(f"{name}_xp18", "xp18", {"parts": rim})]
        for id_, w in wheels().items():
            extra.append((f"{name}_{id_}", id_, {"parts": w.on(name.endswith("right"))}))
        return tyre, extra
    if name == "spoiler_brake_light":
        return {}, [("spoiler_lamp", "spoiler", groups)]
    if name != "body":
        return groups, []
    everything = [(tri, cell, use) for use, some in groups.items() for tri, cell in some]
    left, wings = {}, {}
    for piece in pieces(everything):
        high = in_spoiler(piece)
        for tri, cell, use in piece:
            # The trim beside the rear window stays, though it is one piece with the wings' undersides
            stays = not high or use == "parts" and cell == 6 and max(p[1] for p, _ in tri) < 1.345
            (left if stays else wings).setdefault(use, []).append((tri, cell))
    if not wings:
        raise ValueError("no spoiler found on the body")
    top, lamp, notch = lip([t for some in left.values() for t in some])
    dark = (100, 0, 2, 60)
    return left, [
        ("spoiler", "spoiler", wings),
        ("lip", "lip", {"roof": [(t, 14) for t in top], "parts": [(t, dark) for t in lamp] + [(t, 7) for t in notch]}),
        ("lip_lamp", "lip", {"brake": [([((p[0], p[1], p[2] - .001), n) for p, n in t], dark) for t in lamp]}),
    ]