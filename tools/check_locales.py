"""Verify the six UI catalogs, format arguments and application-owned UI literals."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET
from kotlin_strings import code

ROOT = Path(__file__).resolve().parents[1]
DIRECTORIES = ('values','values-b+zh+Hans','values-b+zh+Hant','values-ja','values-ru','values-ko')
FORMAT = re.compile(r'(?<!%)%(\d+)\$([sdf])')

def catalog(directory):
    result = {}
    for path in (ROOT/'app/src/main/res'/directory).glob('*.xml'):
        for item in ET.parse(path).getroot():
            if item.tag not in ('string','plurals','string-array') or item.get('translatable') == 'false': continue
            key = (item.tag,item.get('name'))
            assert key not in result,f'{directory}: duplicate {key}'
            result[key] = item
    return result

def arguments(item):
    text = ''.join(item.itertext()).replace('%%','')
    return set(FORMAT.findall(text))

def check():
    declared = {item.get('{http://schemas.android.com/apk/res/android}name') for item in
                ET.parse(ROOT/'app/src/main/res/xml/locales_config.xml').getroot()}
    assert declared == {'zh-Hans','zh-Hant','en','ja','ru','ko'},'Application locale declaration differs from the six catalogs'
    base = catalog('values')
    for directory in DIRECTORIES:
        local = catalog(directory)
        assert local.keys() == base.keys(),f'{directory}: missing {base.keys()-local.keys()}, extra {local.keys()-base.keys()}'
        for key,item in local.items():
            assert ''.join(item.itertext()).strip().strip('"'),f'{directory}: empty {key}'
            assert arguments(item) == arguments(base[key]),f'{directory}: format arguments differ for {key}'
    call = re.compile(r'(?:Text|TopBar|ListRow|SwitchRow|ValueRow|toast)\s*\(\s*$|contentDescription\s*=\s*$|(?:IconBtn|PlayerAction)\([^,\n]+,\s*$')
    problems = []
    def inspect(nodes,text,path):
        for item in nodes:
            value = item['value']
            literal = re.sub(r'%\d+\$s','',value).replace('%%','')
            words = set(re.findall('[A-Za-z]+',literal)) - {'KB','MB','GB'}
            ui_literal = call.search(text[max(0,item['start']-150):item['start']]) and words and value not in ('User-Agent',)
            if item['local'] or ui_literal:
                line = text.count('\n',0,item['start'])+1
                problems.append(f'{path.relative_to(ROOT)}:{line}: use a string resource: {value!r}')
            inspect(item['children'],text,path)
    for path in (ROOT/'app/src/main/java').rglob('*.kt'):
        text = path.read_text(encoding='utf-8-sig'); nodes,_ = code(text); inspect(nodes,text,path)
    assert not problems,'\n'.join(problems)
    print(f'OK: {len(base)} resources in all six locales; placeholders and UI source checks passed')

if __name__ == '__main__':
    try: check()
    except (AssertionError,ET.ParseError) as error:
        print(error,file=sys.stderr); sys.exit(1)
