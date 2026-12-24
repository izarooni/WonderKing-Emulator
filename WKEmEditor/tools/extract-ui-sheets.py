"""Finds out which texture every part of a window is drawn from, and writes server/data/ui-sheets.json.

The layout files don't say it: the client has the numbers in its draw functions. This reads a Hex-Rays dump of the client.
    python tools/extract-ui-sheets.py D:/WonderKingUS/Load_dump.c value server/data

A window is a class. Its constructor loads the layout with sub_40FED0 and makes an object of every record (buttons sub_42CEE0,
tab groups sub_42B700, checkboxes sub_42C140). The methods which follow it draw them, either with the number of a texture slot
(ui-slots.json) or with a texture that was loaded by name with sub_41B510 into a member. Both sides are matched by the offset
of the object inside of the class.
"""
import json, os, re, sys
from collections import Counter, defaultdict

dump, value_dir, data_dir = sys.argv[1:4]
src = open(dump, encoding='latin1').read()
slots = {int(k): v['files'] for k, v in json.load(open(os.path.join(data_dir, 'ui-slots.json'))).items() if v['files']}
funcs = []
parts = re.split(r'//----- \(([0-9A-F]{8})\) -+\n', src)
for i in range(1, len(parts), 2):
    funcs.append((int(parts[i], 16), parts[i + 1].split('\n// ')[0]))

def args_at(s, i):
    """Arguments of the call whose '(' is at i"""
    depth, cur, out = 0, '', []
    for j in range(i, len(s)):
        c = s[j]
        if c == '(':
            depth += 1
            if depth == 1: continue
        elif c == ')':
            depth -= 1
            if depth == 0: return [re.sub(r'\s+', ' ', a).strip() for a in out + [cur]], j
        elif c == ',' and depth == 1:
            out.append(cur); cur = ''; continue
        cur += c
    return out, len(s)

def calls(body, name):
    for m in re.finditer(re.escape(name) + r'\(', body):
        a, _ = args_at(body, m.end() - 1)
        yield m.start(), a

class Scope:
    """Resolves expressions such as v1 + 52 or (int *)(this + 4) to byte offsets from this"""
    def __init__(self, body):
        self.body = body
        self.unit = {}
        for m in re.finditer(r'^\s+(?:signed |unsigned )?(\w+) (\**)(\w+)(?:\[\d+\])?;', body, re.M):
            t, stars, name = m.groups()
            self.unit[name] = {'char': 1, '_BYTE': 1, 'void': 1, '__int16': 2, '_WORD': 2}.get(t, 4) if stars else 1
        head = body[:body.find('{')]
        m = re.search(r'(\w+) (\*?)(this)\b', head)
        self.alias = None
        if not re.search(r'\bthis\b', head):
            a = re.search(r'\((?:signed |unsigned )?(\w+) (\*?)a1\b', head)
            if a: self.alias = 'a1'; self.unit['a1'] = {'char': 1, 'void': 1, '__int16': 2}.get(a[1], 4) if a[2] else 1
        self.unit['this'] = ({'char': 1, 'void': 1, '__int16': 2}.get(m[1], 4) if m[2] else 1) if m else 4
    def off(self, e, pos, depth=0):
        e = e.strip()
        cast = None
        while True:
            m = re.match(r'^\((?:unsigned |signed )?(\w+) ?(\**)\)', e)
            if not m or m[1] not in ('int', '_DWORD', 'char', '_BYTE', 'void', '__int16', '_WORD', 'float'): break
            if cast is None or True: cast = {'char': 1, '_BYTE': 1, 'void': 1, '__int16': 2, '_WORD': 2}.get(m[1], 4) if m[2] else 1
            e = e[m.end():].strip()
        if e.startswith('(') and e.endswith(')'): return self.off(e[1:-1], pos, depth)
        if e.startswith('&'):
            m = re.match(r'^&(\w+)\[(\d+)\]$', e)
            if m:
                b = self.off(m[1], pos, depth + 1)
                return None if b is None else b + int(m[2]) * self.unit.get(m[1], 4)
        m = re.match(r'^(\w+)(?: \+ (\d+))?$', e)
        if not m: return None
        name, add = m[1], int(m[2] or 0)
        if name == 'this' or name == self.alias: base = 0
        elif name not in self.unit or depth > 6: return None
        else:
            last = None
            for a in re.finditer(r'(?<![\w>])' + name + r' = ([^;=]+);', self.body[:pos]): last = a
            if not last: return None
            base = self.off(last[1], last.start(), depth + 1)
            if base is None: return None
        return base + add * (cast or self.unit.get(name, 4))

RECORD = 0x8C9628
def record_of(body, pos, args):
    """Record index of the first button a sub_42CEE0 call makes"""
    for a in args[3:]:
        m = re.search(r'(?:dword|unk|byte)_(8C9[0-9A-F]{3})', a)
        if m: return (int(m[1], 16) - RECORD) // 44, True
        m = re.search(r'\b(v\d+)\b', a)
        if m and re.search(r'\*', a) or m and '[' in a:
            last = None
            for x in re.finditer(r'(?<!\w)' + m[1] + r' = (?:\([\w *]+\))?&?(?:dword|unk|byte)_(8C[9A][0-9A-F]{3})', body[:pos]): last = x
            if last: return (int(last[1], 16) - RECORD) // 44, False
    return None, False

loaders = []
for i, (addr, body) in enumerate(funcs):
    for pos, a in calls(body, 'sub_40FED0'):
        m = re.search(r'"value\\\\([^"]+)"', a[0]) if a else None
        if m: loaders.append((i, pos, m[1].replace('\\\\', '/')))
starts = sorted({i for i, _, _ in loaders})

D3D = {'25': 'A1R5G5B5', '26': 'A4R4G4B4', '21': 'A8R8G8B8', '827611204': 'DXT1', '894720068': 'DXT5'}
formats = {}
def member_offset(e, scope, pos):
    """Byte offset of v1[12], *(int *)(v1 + 12), *((int *)v1 + 12) or *v1"""
    e = e.strip()
    m = re.match(r'^(\w+)\[(\d+)\]$', e)
    if m:
        b = scope.off(m[1], pos)
        return None if b is None else b + int(m[2]) * scope.unit.get(m[1], 4)
    m = re.match(r'^\*\((?:_DWORD|int) \*\)(.+)$', e)
    if m: return scope.off(m[1], pos)
    m = re.match(r'^\*\((.+)\)$', e) or re.match(r'^\*(\w+)$', e)
    if m: return scope.off(m[1], pos)

def sheet(expr, scope, pos, members):
    """Files of a slot number, or of the member that holds a loaded texture"""
    if re.match(r'^\d+$', expr): return slots.get(int(expr)) and slots[int(expr)][0], int(expr)
    o = member_offset(expr, scope, pos)
    if o is not None and o in members: return members[o], None
    for a in re.finditer(r'(?<!\w)' + re.escape(expr) + r' = ([^;=]+);', scope.body[:pos]) if re.match(r'^v\d+$', expr) else []:
        r = sheet(a[1].strip(), scope, a.start(), members)
        if r[0]: return r
        t = re.search(r'sub_41B510\(.*?"picdata\\\\([^"]+)"', scope.body[a.start():a.start() + 200], re.S)
        if t: return 'picdata/' + t[1].replace('\\\\', '/'), None
    return None, None

out = {}
for n, (i, pos, file) in enumerate(loaders):
    end = next((s for s in starts if s > i), len(funcs))
    # several layouts in one constructor: calls between this load and the next belong to this one
    later = [p for j, p, _ in loaders if j == i and p > pos]
    body = funcs[i][1]
    scope = Scope(body)
    stop = min(later) if later else len(body)
    group = funcs[i:min(end, i + 40)]
    members = {}
    for _, b in group:
        sc = Scope(b)
        for x in re.finditer(r'sub_41(?:B510|ABD0)\(', b):
            args, stop_at = args_at(b, x.end() - 1)
            t = next((re.match(r'^(?:\(\w+\))?"picdata\\\\([^"]+)"$', q) for q in args if 'picdata' in q), None)
            if not t: continue
            pic = 'picdata/' + t[1].replace('\\\\', '/')
            line = b[b.rfind('\n', 0, x.start()) + 1:x.start()]
            left = line.split(' = ')[0].strip() if ' = ' in line else None
            var = args[0] if 'ABD0' in x[0] else left if left and re.match(r'^(v\d+|result)$', left) else None
            if 'B510' in x[0]:
                w, h, fmt = args[:3]
                formats[pic.lower()] = [int(w), int(h), D3D.get(fmt, fmt)] if w.isdigit() and h.isdigit() else None
            else:
                made = [y for y in re.finditer(r'sub_41B330\((\d+), (\d+), (\d+),', b[:x.start()])]
                if made: formats[pic.lower()] = [int(made[-1][1]), int(made[-1][2]), D3D.get(made[-1][3], made[-1][3])]
            targets = []
            if var:
                around = b[max(0, x.start() - 160):stop_at + 160]
                targets = [y[1] for y in re.finditer(r'([*\w][^\n=;]*?) = ' + re.escape(var) + ';', around)]
            elif left: targets = [left]
            elif 'ABD0' in x[0]: targets = [args[0]]
            for tgt in targets:
                o = member_offset(tgt, sc, x.start())
                if o is not None: members[o] = pic
    buttons = []
    for p, a in calls(body, 'sub_42CEE0'):
        if not pos < p < stop: continue
        rec, single = record_of(body, p, a)
        o = scope.off(a[0], p)
        if rec is not None and o is not None: buttons.append((o, rec))
    objs = {'groups': [], 'checks': []}
    for kind, f in (('groups', 'sub_42B700'), ('checks', 'sub_42C140')):
        for p, a in calls(body, f):
            if pos < p < stop:
                o = scope.off(a[0], p)
                if o is not None: objs[kind].append(o)
    draws, back, kinds = [], Counter(), {'groups': Counter(), 'checks': Counter()}
    for _, b in group:
        sc = Scope(b)
        for f, kind in (('sub_42B3B0', 'b'), ('sub_42B4D0', 'b'), ('sub_42CDC0', 'b'), ('sub_42BCF0', 'groups'), ('sub_42BF30', 'groups'), ('sub_42C5E0', 'checks'), ('sub_42C6F0', 'checks')):
            for p, a in calls(b, f):
                if len(a) < 5: continue
                s, _ = sheet(a[1], sc, p, members)
                if not s: continue
                if kind == 'b':
                    o = sc.off(a[0], p)
                    draws.append((o, s))
                else: kinds[kind][s] += 1
        first = True
        for m in re.finditer(r'sub_41CFE0\(|sub_41B6C0\(', b):
            a, _ = args_at(b, m.end() - 1)
            if len(a) < 13: continue
            at = 6 if b[m.start():].startswith('sub_41CFE0') else 8
            s, slot = sheet(a[at], sc, m.start(), members)
            if s:
                back[s] += 5 if first else 1
                first = False
    known = sorted((o, s) for o, s in draws if o is not None)
    perbutton = {}
    recs = sorted(buttons)
    if recs:
        for k, (o, rec) in enumerate(recs):
            nexto = recs[k + 1][0] if k + 1 < len(recs) else o + 208 * 100
            for j in range(100):
                x = o + 208 * j
                if x >= nexto: break
                c = [s for d, s in known if d <= x and (d >= o - 208 * 100)]
                if c: perbutton[rec + j] = c[-1]
    common = Counter(s for _, s in draws)
    e = {'address': f'{funcs[i][0]:08X}'}
    if back: e['window'] = back.most_common(1)[0][0]
    if common: e['buttons'] = common.most_common(1)[0][0]
    e['byButton'] = {k: v for k, v in perbutton.items() if v != e.get('buttons')}
    for k in kinds:
        if kinds[k]: e[k] = kinds[k].most_common(1)[0][0]
    e['also'] = sorted(set(back) | set(common) | set(members.values()))
    out['value/' + file] = e

# keep buttons within the number the file has
files = {}
for r, _, fs in os.walk(value_dir):
    for f in fs: files[('value/' + os.path.relpath(os.path.join(r, f), value_dir).replace('\\', '/')).lower()] = os.path.join(r, f)
final = {}
for p, e in sorted(out.items(), key=lambda x: x[0].lower()):
    f = files.get(p.lower())
    n = int.from_bytes(open(f, 'rb').read()[16:18], 'little') if f else 0
    e['byButton'] = {str(k): v for k, v in sorted(e['byButton'].items()) if k < n}
    if not e['byButton']: del e['byButton']
    if not f: e['missing'] = True
    final[p] = e
json.dump(final, open(os.path.join(data_dir, 'ui-sheets.json'), 'w'), indent=1)
json.dump({k: v for k, v in sorted(formats.items()) if v}, open(os.path.join(data_dir, 'ui-formats.json'), 'w'), indent=1)
print(len(final), 'layouts loaded;', sum('window' in e for e in final.values()), 'with a window sheet;', sum('buttons' in e for e in final.values()), 'with a button sheet; missing files:', [p for p, e in final.items() if e.get('missing')])
print('no sheet:', [p for p, e in final.items() if 'window' not in e and 'buttons' not in e])
