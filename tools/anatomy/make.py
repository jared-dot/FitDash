"""Makes the pictures of the body for the Muscle Map from BodyParts3D. See docs/ANATOMY.md.
usage: python3 make.py <BodyParts3D clone> <folder for the pictures>
"""
import csv, ctypes, os, re, sys
import cv2
import numpy as np

SOURCE, OUT = sys.argv[1:3]
DATA = f'{SOURCE}/assets/BodyParts3D_data'
S, SHRINK = 3.6, 3                          # pixels a millimeter while drawing, and how much smaller the result is
X0, TOP, WIDE, HIGH = -345., 1652., 690., 1672.   # what's drawn, in the millimeters of the models

# In the order Anatomy.kt reads them, from 1
MUSCLES = ['CHEST', 'FRONT_DELTS', 'SIDE_DELTS', 'REAR_DELTS', 'BICEPS', 'TRICEPS', 'FOREARMS', 'ABS', 'OBLIQUES', 'TRAPS', 'UPPER_BACK', 'LATS', 'LOWER_BACK', 'GLUTES', 'QUADS', 'HAMSTRINGS', 'ADDUCTORS', 'CALVES']
ID = {m: i + 1 for i, m in enumerate(MUSCLES)}
OTHER, TENDON, BONE, SKIN = 19, 20, 21, 22
# The first that fits counts
GROUPS = [
    ('pectoralis major', ID['CHEST']), ('clavicular part of .*deltoid', ID['FRONT_DELTS']), ('acromial part of .*deltoid', ID['SIDE_DELTS']), ('spinal part of .*deltoid', ID['REAR_DELTS']),
    ('biceps brachii|brachialis$|coracobrachialis', ID['BICEPS']), ('triceps brachii|anconeus', ID['TRICEPS']),
    ('rectus abdominis|pyramidalis', ID['ABS']), ('external oblique|internal oblique|transversus abdominis', ID['OBLIQUES']),
    ('descending part of .*trapezius', ID['TRAPS']), ('(transverse|ascending) part of .*trapezius|rhomboid|infraspinatus|teres (major|minor)$|supraspinatus', ID['UPPER_BACK']),
    ('latissimus', ID['LATS']), ('iliocostalis (lumborum|thoracis)|longissimus thoracis|spinalis thoracis|multifidus|quadratus lumborum', ID['LOWER_BACK']),
    ('gluteus', ID['GLUTES']), ('rectus femoris|vastus', ID['QUADS']), ('biceps femoris|semitendinosus|semimembranosus', ID['HAMSTRINGS']),
    ('adductor (longus|brevis|magnus|minimus)|gracilis|pectineus', ID['ADDUCTORS']), ('gastrocnemius|soleus|plantaris$', ID['CALVES']),
    ('(flexor|extensor) (carpi|digitorum (superficialis|profundus)|pollicis longus|indicis)|extensor digitorum$|extensor digiti minimi|brachioradialis|pronator teres|palmaris longus|(left|right) extensor pollicis brevis'
     '|abductor pollicis longus|supinator|humeral head of|ulnar head of|radial head of', ID['FOREARMS']),
    ('calcaneal tendon|intermediate tendon|linea alba|retinaculum|inguinal ligament', TENDON), ('^skin$', SKIN),
    ('sternocleido|scalen|sternohyoid|omohyoid|sternothyroid|thyrohyoid|levator scap|splenius|semispinalis|longissimus c|iliocostalis c|serratus|pectoralis minor|tibialis|fibularis|hallucis longus|digitorum longus|sartorius'
     '|tensor fasciae|popliteus|subscapularis|psoas|iliacus|obturator|gemell|quadratus femoris|piriformis|intercostal|subclavius|spinalis cervicis|digastric|mylohyoid', OTHER),
    ('femur|tibia$|fibula$|humerus|radius$|ulna$|scapula|clavicle|patella|hip bone|sacrum|vertebra|^atlas|^axis|manubrium|sternum|xiphoid|\\brib\\b|calcaneus|talus|interosseous membrane|costal cartilage|mandible|occipital bone|frontal bone|coccy', BONE)]


def load():
    """Every triangle that's needed, with normals that run smoothly over the surface."""
    have = {f[:-4] for f in os.listdir(f'{DATA}/stl')}
    names = [r[:2] for r in csv.reader(open(f'{DATA}/parts_list_e.txt', encoding='utf-8', errors='replace'), delimiter='\t', quoting=csv.QUOTE_NONE) if r and r[0] in have]
    kind = np.dtype([('n', '<f4', 3), ('v', '<f4', (3, 3)), ('a', '<u2')])
    points, normals, groups, parts, kept = [], [], [], [], []
    for file, name in names:
        group = next((g for words, g in GROUPS if re.search(words, name)), None)
        if group is None:
            continue
        t = np.fromfile(f'{DATA}/stl/{file}.stl', kind, offset=84)['v']
        k = np.round(t.reshape(-1, 3) * 50).astype(np.int64) + 200000
        _, same = np.unique((k[:, 0] << 40) + (k[:, 1] << 20) + k[:, 2], return_inverse=True)
        flat = np.repeat(np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]), 3, 0)
        n = np.stack([np.bincount(same, flat[:, a]) for a in range(3)], 1)
        n /= np.linalg.norm(n, axis=1, keepdims=True) + 1e-9
        points.append(t.astype('f4')); normals.append(n[same].reshape(-1, 3, 3).astype('f4')); groups.append(np.full(len(t), group, 'u1')); parts.append(np.full(len(t), len(kept), 'u2')); kept.append(name)
    return np.concatenate(points), np.concatenate(normals), np.concatenate(groups), np.concatenate(parts), kept


POINTS, NORMALS, GROUP, PART, NAMES = load()
raster = ctypes.CDLL(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'raster.so')).raster
at = lambda a: a.ctypes.data_as(ctypes.c_void_p)


def only(words):
    return np.isin(PART, [i for i, n in enumerate(NAMES) if re.search(words, n)])


def shoot(use, back):
    """Depth, where the surface faces (right, up, toward you), group and part for every pixel."""
    w, h = round(WIDE * S), round(HIGH * S)
    d = np.full((h, w), -1e9, 'f4'); n = np.zeros((h, w, 3), 'f4'); g = np.zeros((h, w), 'u1'); q = np.zeros((h, w), 'u2')
    use = use.astype('u1')
    raster(at(POINTS), at(NORMALS), at(GROUP), at(PART), ctypes.c_long(len(POINTS)), w, h, ctypes.c_float(S), ctypes.c_float(X0), ctypes.c_float(TOP), 1 if back else -1, at(d), at(n), at(g), at(q), at(use))
    n /= np.linalg.norm(n, axis=2, keepdims=True) + 1e-9
    f = n[..., 1] * (1 if back else -1)
    n = np.where(f[..., None] < 0, -n, n)
    return d, np.stack([n[..., 0] * (-1 if back else 1), n[..., 2], np.abs(f)], 2), g, q


blur = lambda a, r: cv2.GaussianBlur(a, (0, 0), r)


def smooth(a, b, x):
    t = np.clip((x - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


def head(X, Z, d, v, g):
    """A plain oval instead of the head. A real face would be the first thing anyone looks at, and it isn't what this is about."""
    b, l, r = int(260 * S), int(233 * S), int(457 * S)
    box = slice(0, b), slice(l, r)
    u = np.clip((Z[box][:, 0] - 1532.5) / 109, -1, 1)
    inside = np.abs(X[box]) < (76.5 * np.sqrt(1 - u * u) * (1 + .17 * u - .03 * u * u))[:, None]
    round_ = 74.
    deep = np.minimum(cv2.distanceTransform(inside.astype('u1'), cv2.DIST_L2, 5) / S, round_)
    up = np.sqrt(np.clip(round_ ** 2 - (round_ - deep) ** 2, 0, None)); w = inside.astype('f4')
    even = lambda r: blur(up * w, r * S) / np.maximum(blur(w, r * S), 1e-3) * inside
    up = even(4)
    up = .5 * up + .5 * even(9)
    up = .5 * up + .5 * even(13)
    n = np.dstack([-cv2.Sobel(up, cv2.CV_32F, 1, 0, ksize=5) / 128 * S, cv2.Sobel(up, cv2.CV_32F, 0, 1, ksize=5) / 128 * S, np.ones_like(up)])
    n /= np.linalg.norm(n, axis=2, keepdims=True)
    low = smooth(1392, 1412, Z[box])[..., None]
    v[box] = v[box] * (1 - low) + n * low
    d[box] = np.where(inside, up + (d[box][inside].max() - up.max()), -1e9)
    g[box] = np.where(inside, SKIN, 0)
    whole = np.zeros_like(X); whole[box] = inside
    return whole


def light(v):
    key = np.array([-.42, .5, .76]); fill = np.array([.6, .1, .79])
    key /= np.linalg.norm(key); fill /= np.linalg.norm(fill)
    half = key + np.array([0, 0, 1]); half /= np.linalg.norm(half)
    return .16 + .62 * np.clip(v @ key, 0, 1) + .24 * np.clip(v @ fill, 0, 1) - .2 * (1 - v[..., 2]) ** 2, np.clip(v @ half, 0, 1) ** 26


def shadow(d, on):
    """Darker where something close by stands out further, in three sizes."""
    f = np.where(on, d, d[on].min() - 60).astype('f4'); o = np.zeros_like(d)
    for r, k, w in ((5, 2.2, .35), (16, 7., .45), (50, 22., .4)):
        o += w * np.clip((blur(f, r) - f) / k, 0, 1)
    return np.clip(o, 0, 1)


def side(back):
    d, v, g, q = shoot(GROUP != SKIN, back)
    h, w = d.shape
    X, Z = np.meshgrid(((np.arange(w) + .5) / S + X0).astype('f4'), (TOP - (np.arange(h) + .5) / S).astype('f4'))
    if not back:
        # What lies over the abdominals is only a sheet of tendon. Under it is the muscle people know.
        g = np.where((g == ID['OBLIQUES']) & (np.abs(X) < 62) & (Z > 1040), ID['ABS'], g)
        dr, vr, gr, _ = shoot(only('rectus abdominis|pyramidalis|linea alba'), back)
        under = (gr > 0) & np.isin(g, (ID['OBLIQUES'], ID['ABS'], TENDON))
        g = np.where(under, np.where(gr == TENDON, TENDON, ID['ABS']), g); d = np.where(under, dr, d); v = np.where(under[..., None], vr, v)
    else:
        # The same sheet lies over the lower back, between the lats and the pelvis
        dl, vl, gl, _ = shoot(only('iliocostalis lumb|longissimus thor|spinalis thor|multifidus|quadratus lumb|iliocostalis thor|sacrum|lumbar vert|hip bone'), back)
        cut = (np.abs(X) < 16 + np.clip(1130 - Z, 0, 400) * .42) & (Z < 1130) & (g == ID['LATS'])
        on = cut & (gl > 0)
        d = np.where(on, dl, d); v = np.where(on[..., None], vl, v); g = np.where(cut, ID['LOWER_BACK'], g)
    ds, vs, gs, _ = shoot(GROUP == SKIN, back)
    oval = head(X, Z, ds, vs, gs)
    # How much of each pixel is skin: the head, the hands past the wrist, and the feet
    x = np.abs(X)
    neck = 1512 - (X / 52) ** 2 * 46 if back else np.full_like(X, 1400)
    skin = np.where(oval > 0, np.where((g > 0) & (g != BONE), smooth(-4, 4, Z - neck), 1.), 0)
    skin = np.maximum(skin, smooth(-26, 10, ((x - 262) * 56 + (824 - Z) * 250) / 256) * (x > 200))
    skin = np.maximum(skin, smooth(-34, 8, (58 if back else 74) - Z)) * (gs > 0)

    on = g > 0
    lum, shine = light(v); dark = shadow(d, on)
    edge = np.zeros_like(d)
    for step in ((0, 1), (1, 0), (0, -1), (-1, 0)):
        edge = np.maximum(edge, (np.roll(g, step, (0, 1)) != g) | (np.roll(q, step, (0, 1)) != q))
    chin = 0 if back else blur(np.roll(oval, int(9 * S), 0), 6 * S)
    lum = lum * (1 - .72 * dark) * (1 - .55 * np.clip(blur(edge.astype('f4'), 1.5) * 1.6, 0, 1)) * (1 - .62 * chin); shine = shine * (1 - dark) * (1 - chin)
    lum2, shine2 = light(vs); dark = shadow(ds, gs > 0)
    lum = lum * (1 - skin) + lum2 * (1 - .6 * dark) * skin; shine = shine * (1 - skin) + shine2 * (1 - dark) * .6 * skin
    # Half is the color itself, 0 black and 1 white
    tone = np.clip(np.where(lum < .62, .5 * lum / .62, .5 + .5 * (lum - .62) / .9) + shine * .13, 0, 1)
    return tone, np.clip(np.where(on, 1 - skin, 0) + skin, 0, 1), np.where(on & (skin < .97), g, np.where(skin > .02, SKIN, 0)), skin * on


def tidy(ids):
    """Specks too small to see or tap go to what's around them."""
    for i in np.unique(ids):
        if i == 0:
            continue
        n, label, stats, _ = cv2.connectedComponentsWithStats((ids == i).astype('u1'), connectivity=8)
        for k in range(1, n):
            if stats[k, 4] < 45:
                x, y, w, h = stats[k, :4]
                a = slice(max(y - 2, 0), y + h + 2), slice(max(x - 2, 0), x + w + 2)
                me = label[a] == k
                near = ids[a][(cv2.dilate(me.astype('u1'), np.ones((3, 3))) > 0) & ~me]; near = near[near > 0]
                if len(near):
                    ids[a][me] = np.bincount(near).argmax()
    return ids


small = lambda a: cv2.resize(a.astype('f4'), None, fx=1 / SHRINK, fy=1 / SHRINK, interpolation=cv2.INTER_AREA)
for back in (False, True):
    k = SHRINK
    tone, cover, ids, skin = side(back)
    h, w = (n // k * k for n in tone.shape)
    tone, cover, ids, skin = (a[:h, :w] for a in (tone, cover, ids, skin))
    weight = cover + 1e-6
    tone = small(tone * weight) / small(weight); skin = small(skin * weight) / small(weight); cover = small(cover)
    # The group most of a pixel belongs to
    cells = ids.reshape(h // k, k, w // k, k).transpose(0, 2, 1, 3).reshape(-1, k * k); best = np.zeros(len(cells), 'u1'); votes = np.zeros(len(cells), 'i4')
    for i in np.unique(ids):
        if i:
            c = (cells == i).sum(1); more = c > votes; best[more] = i; votes[more] = c[more]
    ids = tidy(best.reshape(h // k, w // k)); ids[cover < .02] = 0
    # The light goes on past the edge, so squeezing the picture leaves no dark seam around the body
    there = (cover > .5).astype('f4'); fill = tone * there
    for r in (3, 9, 31):
        around = cv2.blur(there, (r, r)); new = (there == 0) & (around > 0)
        fill[new] = (cv2.blur(fill * there, (r, r)) / np.maximum(around, 1e-6))[new]; there[new] = 1
    fill[there == 0] = .5
    byte = lambda a: (np.clip(a, 0, 1) * 255).round().astype('u1')
    name = 'body_back' if back else 'body_front'
    cv2.imwrite(f'{OUT}/{name}.webp', byte(fill), [cv2.IMWRITE_WEBP_QUALITY, 88])
    # Over 100 means without any loss, which the numbers need
    cv2.imwrite(f'{OUT}/{name}_map.webp', np.dstack([byte(cover), byte(skin) * (ids > 0), ids * 8]).astype('u1'), [cv2.IMWRITE_WEBP_QUALITY, 101])
    print(name, fill.shape, len(np.unique(ids)) - 1, 'groups')
