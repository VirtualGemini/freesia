#!/usr/bin/env python3
"""Regenerate the offline place-name index from local ip2region, GeoNames and CLDR data."""

import argparse
import json
import re
import struct
import subprocess
import unicodedata
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path
from zipfile import ZipFile

TOOLS = Path(__file__).resolve().parent
RESOURCES = TOOLS.parents[1] / 'freesia-system/src/main/resources/ip2region'


def places_in(path, family):
    # ip2region xdb v3: two addresses followed by length and a 32-bit data pointer.
    data = path.read_bytes()
    first, last = struct.unpack_from('<II', data, 8)
    size = 14 if family == 4 else 38
    if (struct.unpack_from('<H', data)[0] != 3 or data[16] != family or data[18] != 4
            or not 0 < first <= last <= len(data) - size or (last - first) % size):
        raise ValueError(f'Unsupported xdb format: {path}')
    places = set()
    for pos in range(first, last + 1, size):
        length, offset = struct.unpack_from('<HI', data, pos + size - 6)
        _, state, city, _, country = data[offset:offset + length].decode().split('|')
        if country != '0':
            places.add((country, state, city))
    return sorted(places)


def alternate_names(source):
    # Normalize in batches; ICU is only needed when rebuilding this resource.
    rows = []
    with ZipFile(source / 'alternateNamesV2.zip') as archive, archive.open('alternateNamesV2.txt') as file:
        for line in file:
            fields = line.split(b'\t', 8)
            if fields[2] not in (b'en', b'zh', b'zh-CN', b'zh-Hans') or fields[6] or fields[7]:
                continue  # Exclude colloquial and historical names.
            rows.append(b'\t'.join(fields[1:5]))
            if len(rows) >= 50000:
                yield from simplified(rows)
                rows.clear()
        if rows:
            yield from simplified(rows)


def simplified(rows):
    result = subprocess.run(['uconv', '-x', 'Traditional-Simplified'], check=True,
                            input=b'\n'.join(rows), stdout=subprocess.PIPE)
    for line in result.stdout.decode().split('\n'):
        yield line.split('\t')


def names_by_id(source):
    english, chinese = {}, {}
    aliases = defaultdict(list)
    for key, language, name, preferred in alternate_names(source):
        if language == 'en':
            if preferred or key not in english:
                english[key] = name
        elif re.fullmatch('[\u3400-\u9fff·]+', name):
            aliases[key].append(name)
            score = (language in ('zh-CN', 'zh-Hans'), bool(preferred))
            if key not in chinese or score > chinese[key][0]:
                chinese[key] = score, name
    return english, {key: name for key, (_, name) in chinese.items()}, aliases


def normalize(text):
    return ''.join(c for c in unicodedata.normalize('NFKD', text.casefold()) if c.isalnum())


def short(text):
    return re.sub(r'^(state of |province of |region of |department of )|[省市]$| '
                  r'(state|province|district|department|prefecture|oblast|region|county|governorate|'
                  r'autonomous region|municipality)$', '', text.lower())


def forms(text):
    return {normalize(short(text)), normalize(text)} - {'', '0'}


def subdivisions(source, lang):
    return {el.attrib['type']: el.text for el in ET.parse(source / f'{lang}.xml').iter('subdivision')
            if 'alt' not in el.attrib}


def match_states(source, places, names, result):
    english, chinese, aliases = names
    ids, translations, states = {}, {}, {}
    candidates = defaultdict(set)
    for line in (source / 'admin1CodesASCII.txt').read_text(encoding='utf-8').splitlines():
        key, name, ascii_name, gid = line.split('\t')
        ids[key] = gid
        for alias in (name, ascii_name, english.get(gid, ''), *aliases.get(gid, ())):
            for form in forms(alias):
                candidates[key[:2], form].add(key)
    zh = subdivisions(source, 'zh')
    for key, name in subdivisions(source, 'en').items():
        if key not in zh:
            continue
        country = key[:2].upper()
        for form in forms(name) | forms(zh[key]):
            translations[country, form] = name if country == 'CN' else zh[key]
    for country, state in sorted({(cc, state) for cc, state, _ in places if state and state != '0'}):
        for form in (normalize(state), normalize(short(state))):
            keys = candidates[country, form]
            if len(keys) == 1:
                states[country, state] = next(iter(keys))
                break
        gid = ids.get(states.get((country, state)))
        name = (translations.get((country, normalize(state)))
                or (english if country == 'CN' else chinese).get(gid)
                or translations.get((country, normalize(short(state)))))
        if name:
            result[country][state] = name
    return states


def match_cities(source, places, names, states, result):
    english, chinese, aliases = names
    targets = {(cc, normalize(city)) for cc, _, city in places}
    candidates = defaultdict(list)
    with ZipFile(source / 'cities500.zip') as archive, archive.open('cities500.txt') as file:
        for line in file:
            fields = line.decode().split('\t')
            gid, country = fields[0], fields[8]
            key = country + '.' + fields[10]
            if country == 'TW':
                country = 'CN'  # Match the bundled xdb's administrative keys.
            if country == 'CN':
                variants = {form for alias in aliases.get(gid, ()) for form in forms(alias)}
                name = english[gid] if len(english.get(gid, '')) >= 3 else fields[2]
            else:
                variants = {normalize(v) for v in (fields[1], fields[2], english.get(gid, ''))}
                name = chinese.get(gid)
            for form in variants:
                if country == 'CN' or (country, form) in targets:
                    candidates[country, form].append((key, int(fields[14]), name))
    for country, state, city in places:
        if not city or city in ('0', 'Reserved'):
            continue
        rows = candidates[country, normalize(city)]
        if not rows and country == 'CN':
            rows = candidates[country, normalize(short(city))]
        key = states.get((country, state))
        same = [r for r in rows if r[0] == key or (state == '台湾省' and r[0].startswith('TW.'))]
        if not same and len({r[2] for r in rows}) != 1:
            continue  # Ambiguous or absent: the API falls back to a parent region.
        name = max(same or rows, key=lambda row: row[1])[2]
        if name and (country != 'CN' or name.isascii()):
            result[country][state + '|' + city] = name


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path, help='Local GeoNames and CLDR input directory')
    parser.add_argument('--output', type=Path, default=RESOURCES / 'names.json')
    args = parser.parse_args()
    places = sorted({place for v in (4, 6) for place in places_in(RESOURCES / f'ip2region_v{v}.xdb', v)})
    names = names_by_id(args.source)
    result = defaultdict(dict)
    states = match_states(args.source, places, names, result)
    match_cities(args.source, places, names, states, result)
    # CLDR subdivisions can contain traditional characters as well.
    keys = [(cc, key) for cc, labels in result.items() if cc != 'CN' for key in labels]
    rows = [result[cc][key].encode() for cc, key in keys]
    converted = list(simplified(rows))
    if len(converted) != len(keys):
        raise ValueError('Unexpected number of translated place names')
    for (country, key), (name,) in zip(keys, converted):
        result[country][key] = name
    for country, labels in json.loads((TOOLS / 'overrides.json').read_text(encoding='utf-8')).items():
        result[country].update(labels)
    args.output.write_text(json.dumps(result, ensure_ascii=False, sort_keys=True, indent=2) + '\n', encoding='utf-8')
    print(f'{sum(map(len, result.values()))} place names written to {args.output}')


if __name__ == '__main__':
    main()
