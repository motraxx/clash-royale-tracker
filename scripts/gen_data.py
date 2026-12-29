#!/usr/bin/env python3
"""Generates CardsData.java from app/data/cards.json (no Android/JSON dependencies)."""
import json
from pathlib import Path

base = Path(__file__).resolve().parent.parent / 'app'
cards = json.loads((base / 'data' / 'cards.json').read_text(encoding='utf-8'))
out = base / 'gen' / 'com' / 'crtracker' / 'standalone' / 'CardsData.java'
out.parent.mkdir(parents=True, exist_ok=True)

def esc(s):
    # JSON string escaping is a valid Java string literal subset (ASCII-only output).
    return json.dumps(str(s), ensure_ascii=True)[1:-1]

lines = []
for c in cards:
    cid = c.get('id')
    if cid is None:
        continue
    name = c.get('name') or c.get('key') or str(cid)
    typ = c.get('type') or 'Troop'
    try:
        cost = int(c.get('elixir'))
    except Exception:
        cost = -1
    key = str(c.get('key') or '')
    lines.append(f'        add({int(cid)}, "{esc(str(name))}", {cost}, "{esc(str(typ))}", "{esc(key)}");')

src = '''package com.crtracker.standalone;

import java.util.HashMap;
import java.util.Map;

/** Generated from app/data/cards.json by scripts/gen_data.py. */
final class CardsData {
    static final Map<Integer, String> NAMES = new HashMap<>();
    static final Map<Integer, String> TYPES = new HashMap<>();
    static final Map<Integer, Integer> COSTS = new HashMap<>();
    static final Map<Integer, String> KEYS = new HashMap<>();

    private CardsData() {}

    private static void add(int id, String name, int cost, String type, String key) {
        NAMES.put(id, name);
        TYPES.put(id, type);
        if (cost >= 0) COSTS.put(id, cost);
        if (key != null && !key.isEmpty()) KEYS.put(id, key);
    }

    static {
%s
    }

    static String name(int id) {
        String n = NAMES.get(id);
        return n != null ? n : ("Unknown card (" + id + ")");
    }

    static String type(int id) {
        String t = TYPES.get(id);
        return t != null ? t : "Troop";
    }

    static Integer cost(int id) {
        return COSTS.get(id);
    }

    static String key(int id) {
        return KEYS.get(id);
    }
}
''' % '\n'.join(lines)

out.write_text(src, encoding='utf-8')
print(f'[gen_data] {len(lines)} cards -> {out}')
