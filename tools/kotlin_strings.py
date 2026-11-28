"""Small Kotlin literal lexer used by the localization source guard."""
import json, pathlib, re

ROOT = pathlib.Path(__file__).resolve().parents[1]
HAN = re.compile(r'[\u3400-\u9fff]')

def char_end(s, i):
    j = i + 1
    while j < len(s):
        if s[j] == '\\': j += 2
        elif s[j] == "'": return j + 1
        else: j += 1
    raise ValueError(('char', i))

def code(s, i=0, stop=False):
    nodes = []; depth = 0
    while i < len(s):
        if s.startswith('//', i):
            j = s.find('\n', i); i = len(s) if j < 0 else j + 1
        elif s.startswith('/*', i):
            count = 1; i += 2
            while count:
                if s.startswith('/*', i): count += 1; i += 2
                elif s.startswith('*/', i): count -= 1; i += 2
                else: i += 1
        elif s[i] == "'": i = char_end(s, i)
        elif s[i] == '"':
            node = string(s, i); nodes.append(node); i = node['end']
        elif s[i] == '{': depth += 1; i += 1
        elif s[i] == '}':
            if stop and depth == 0: return nodes, i
            depth -= 1; i += 1
        else: i += 1
    return nodes, i

def string(s, start):
    raw = s.startswith('"""', start); quote = '"""' if raw else '"'; i = start + len(quote)
    parts = []; buf = ''; args = []; children = []
    while i < len(s):
        if s.startswith(quote, i):
            parts.append(buf)
            def decode(v):
                if raw: return v
                return json.loads('"' + v.replace('\\$', '$') + '"')
            decoded = [decode(p) for p in parts]
            value = ''.join(p.replace('%','%%') + (f'%{n+1}$s' if n < len(args) else '') for n,p in enumerate(decoded)) if args else decoded[0]
            return dict(start=start,end=i+len(quote),value=value,args=args,children=children,local=any(HAN.search(p) for p in decoded))
        if not raw and s[i] == '\\': buf += s[i:i+2]; i += 2; continue
        if s.startswith('${', i):
            parts.append(buf); buf = ''; nested, end = code(s, i+2, True)
            args.append((i+2,end)); children.extend(nested); i = end+1; continue
        if s[i] == '$' and (m := re.match(r'\$([A-Za-z_][A-Za-z_0-9]*)',s[i:])):
            parts.append(buf); buf = ''; args.append((i+1,i+len(m[0]))); i += len(m[0]); continue
        buf += s[i]; i += 1
    raise ValueError(('string',start))
