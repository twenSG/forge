#!/usr/bin/env python3
"""Packs recent MTGO tournament decks for the "Meta Decks" of the mobile app.

usage: metaDecks.py <checkout of modometa/modometa-mtgo-data> <meta-decks.zip>

The zip holds index.txt and one text file for each format and month:
    index.txt               updated <date>, then format|month|id|date|name|number of decks
    Standard/2026-12.txt    "=<id>" starts a tournament, "[metadata]" a deck in the .dck format
Data: https://github.com/modometa/modometa-mtgo-data (MIT License, Copyright (c) 2026 David Fischer)
"""
import collections
import datetime
import json
import pathlib
import re
import sys
import zipfile

DAYS = 183
FORMATS = {'Standard': 'Standard', 'Pioneer': 'Pioneer', 'Modern': 'Modern', 'Pauper': 'Pauper',
           'Legacy': 'Legacy', 'Vintage': 'Vintage', 'Commander': 'Duel Commander'}


def clean(text):
    return re.sub(r'[|\[\]\r\n;]', ' ', str(text)).strip()


def deck_lines(number, deck, commander):
    main, side = deck.get('Mainboard') or [], deck.get('Sideboard') or []
    if sum(c['Count'] for c in main) < 40:
        return None
    lines = ['[metadata]', f"Name={number:02d} {clean(deck['Player'])} {clean(deck['Result'])}", '[Main]']
    lines += [f"{c['Count']} {c['CardName']}" for c in main]
    if side:
        lines.append('[commander]' if commander else '[sideboard]')
        lines += [f"{c['Count']} {c['CardName']}" for c in side]
    return lines


def main(source, target):
    events = []
    first = None
    root = pathlib.Path(source, 'Tournaments', 'MTGO')
    today = datetime.datetime.now(datetime.timezone.utc).date()
    for path in root.glob('*/*/*/*.json'):
        date = '-'.join(path.parts[-4:-1])
        if date < str(today - datetime.timedelta(days=DAYS)):
            continue
        with open(path, encoding='utf-8') as f:
            data = json.load(f)
        fmt = FORMATS.get(data['Tournament']['Formats'])
        if fmt is None:
            continue
        decks = [deck_lines(i + 1, d, fmt == 'Duel Commander') for i, d in enumerate(data['Decks'] or [])]
        decks = [d for d in decks if d]
        if decks:
            events.append((date, fmt, clean(path.stem), clean(data['Tournament']['Name']), decks))
    events.sort(key=lambda e: (e[0], e[2]), reverse=True)
    if len(events) < 500:
        sys.exit(f'only {len(events)} tournaments found, keeping the old pack')

    index = ['updated ' + events[0][0]]
    months = collections.defaultdict(list)
    for date, fmt, ident, name, decks in events:
        month = date[:7]
        index.append(f'{fmt}|{month}|{ident}|{date}|{name}|{len(decks)}')
        months[fmt, month].append('=' + ident)
        for deck in decks:
            months[fmt, month] += deck
    # fixed times, so that the same decks give the same file
    with zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        def add(name, lines):
            z.writestr(zipfile.ZipInfo(name), '\n'.join(lines) + '\n', zipfile.ZIP_DEFLATED, 9)
        add('index.txt', index)
        for (fmt, month), lines in sorted(months.items()):
            add(f'{fmt}/{month}.txt', lines)
    print(f'{len(events)} tournaments, {sum(len(e[4]) for e in events)} decks, '
          f'{pathlib.Path(target).stat().st_size / 1e6:.1f} MB, up to {events[0][0]}')


if __name__ == '__main__':
    main(*sys.argv[1:])
