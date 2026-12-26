#!/usr/bin/env python3
"""Packs recent MTGO tournament decks for the "Meta Decks" of the mobile app.

usage: metaDecks.py <checkout of modometa/modometa-mtgo-data> <meta-decks.zip> [<checkout of Badaro/MTGOFormatData>]

The zip holds index.txt and one text file for each format and month:
    index.txt               updated <date>, then format|month|id|date|name|number of decks
    Standard/2026-12.txt    "=<id>" starts a tournament, "[metadata]" a deck in the .dck format
Data: https://github.com/modometa/modometa-mtgo-data (MIT License, Copyright (c) 2026 David Fischer)
Archetypes: https://github.com/Badaro/MTGOFormatData (MIT License, Copyright (c) 2021-2026 MTGOFormatData Project Team)
Without the archetypes, or for a deck that fits none, a deck gets the name of its most typical card.
"""
import collections
import datetime
import json
import math
import pathlib
import re
import sys
import zipfile

DAYS = 183
FORMATS = {'Standard': 'Standard', 'Pioneer': 'Pioneer', 'Modern': 'Modern', 'Pauper': 'Pauper',
           'Legacy': 'Legacy', 'Vintage': 'Vintage', 'Commander': 'Duel Commander'}


def clean(text):
    return re.sub(r'[|\[\]\r\n;]', ' ', str(text)).strip()


COLOR_NAMES = {'': 'Colorless', 'W': 'Mono White', 'U': 'Mono Blue', 'B': 'Mono Black', 'R': 'Mono Red', 'G': 'Mono Green',
               'WU': 'Azorius', 'UB': 'Dimir', 'BR': 'Rakdos', 'RG': 'Gruul', 'WG': 'Selesnya',
               'WB': 'Orzhov', 'UR': 'Izzet', 'BG': 'Golgari', 'WR': 'Boros', 'UG': 'Simic',
               'WUB': 'Esper', 'UBR': 'Grixis', 'BRG': 'Jund', 'WRG': 'Naya', 'WUG': 'Bant',
               'WBG': 'Abzan', 'WUR': 'Jeskai', 'UBG': 'Sultai', 'WBR': 'Mardu', 'URG': 'Temur',
               'WUBRG': '5 Color'}
BASICS = {'Plains', 'Island', 'Swamp', 'Mountain', 'Forest', 'Wastes'}


def cards(deck, zone):
    """The front faces of the cards, with their numbers."""
    result = collections.Counter()
    for c in deck.get(zone) or []:
        result[c['CardName'].split(' // ')[0].split('/')[0].strip()] += c['Count']
    return result


class Archetypes:
    """Names decks by the rules of MTGOFormatData."""

    def __init__(self, root, fmt):
        self.rules, self.fallbacks, self.lands, self.spells = [], [], {}, {}
        self.decks = 0
        self.known = []  # decks with a name, to compare the others with
        self.count = collections.Counter()  # of the names
        self.common = collections.Counter()  # in how many decks a card is
        if not root:
            return
        formats = pathlib.Path(root, 'Formats')
        self.rules = [self.read(p) for p in sorted(formats.glob(f'{fmt}/Archetypes/*.json'))]
        self.fallbacks = [self.read(p) for p in sorted(formats.glob(f'{fmt}/Fallbacks/*.json'))]
        for path in (formats / 'card_colors.json', formats / fmt / 'color_overrides.json'):
            if path.exists():
                colors = self.read(path)
                self.lands.update((c['Name'], c['Color']) for c in colors.get('Lands') or [])
                self.spells.update((c['Name'], c['Color']) for c in colors.get('NonLands') or [])

    @staticmethod
    def read(path):
        return json.loads(re.sub(r',(\s*[\]}])', r'\1', path.read_text(encoding='utf-8-sig')))

    @staticmethod
    def fits(rule, main, side):
        for condition in rule.get('Conditions') or []:
            kind = condition['Type'].lower()
            zone = side if kind.endswith('sideboard') and not kind.endswith('mainorsideboard') else main
            if kind.endswith('mainorsideboard') or kind == 'doesnotcontain':
                zone = main | side
            found = sum(1 for c in condition['Cards'] if c in zone)
            if kind.startswith('doesnotcontain'):
                ok = found == 0
            elif kind.startswith('oneormore'):
                ok = found >= 1
            elif kind.startswith('twoormore'):
                ok = found >= 2
            else:
                ok = condition['Cards'][0] in zone
            if not ok:
                return False
        return True

    def color(self, main):
        lands = set(''.join(self.lands.get(c, '') for c in main))
        spells = set(''.join(self.spells.get(c, '') for c in main))
        found = lands & spells if lands else spells
        text = ''.join(c for c in 'WUBRG' if c in found)
        return COLOR_NAMES.get(text, '4 Color')

    def title(self, rule, main):
        # AzoriusControl -> Azorius Control
        name = re.sub(r'(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])', ' ', rule['Name'])
        name = re.sub(r'^4c\b', '4 Color', re.sub(r'^UB\b', 'Dimir', name))
        return f'{self.color(main)} {name}' if rule.get('IncludeColorInName') else name

    def by_rules(self, deck):
        main, side = set(cards(deck, 'Mainboard')), set(cards(deck, 'Sideboard'))
        matches = []
        for rule in self.rules:
            if self.fits(rule, main, side):
                variants = [v for v in rule.get('Variants') or [] if self.fits(v, main, side)]
                matches.append((len(rule.get('Conditions') or []), variants[0] if variants else rule))
        if matches:
            return self.title(min(matches, key=lambda m: m[0])[1], main)
        return None

    def learn(self, deck):
        """The first pass over all decks."""
        main = cards(deck, 'Mainboard')
        self.decks += 1
        self.common.update(main.keys())
        name = self.by_rules(deck)
        if name:
            self.count[name] += 1
            if self.count[name] <= 40:  # enough to compare with
                self.known.append((name, main))
        return name

    def guess(self, deck):
        """The name of a deck that fits no rule: that of a very similar deck, or of its most typical card."""
        main = cards(deck, 'Mainboard')
        for card in BASICS:
            del main[card]
        size = sum(main.values()) or 1
        best, name = 0, None
        for other_name, other in self.known:
            same = sum(min(n, other[c]) for c, n in main.items())
            if same > best:
                best, name = same, other_name
        if best >= 0.6 * size:
            return name
        shared = [(sum(n for c, n in main.items() if c in f['CommonCards']), f) for f in self.fallbacks]
        most = max(shared, key=lambda s: s[0], default=(0, None))
        if most[0] >= 0.15 * size:
            return self.title(most[1], main)
        spells = [c for c in main if c not in self.lands]
        if not spells:
            return 'Lands'
        typical = max(spells, key=lambda c: (main[c] * math.log((self.decks + 1) / self.common[c]), c))
        color = self.color(main) + ' ' if self.spells else ''
        return color + typical


def deck_lines(number, deck, name, commander):
    main, side = deck.get('Mainboard') or [], deck.get('Sideboard') or []
    if sum(c['Count'] for c in main) < 40:
        return None
    lines = ['[metadata]', f"Name={number:02d} {clean(name)} ({clean(deck['Result'])})", '[Main]']
    lines += [f"{c['Count']} {c['CardName']}" for c in main]
    if side:
        lines.append('[commander]' if commander else '[sideboard]')
        lines += [f"{c['Count']} {c['CardName']}" for c in side]
    return lines


def archetype_cards(events):
    """rival.txt, for the AI: how often each archetype plays a card, and how typical the card is for it (0 to 100)."""
    decks = collections.defaultdict(lambda: collections.defaultdict(list))
    for _, fmt, _, _, event in events:
        for deck in event:
            name = re.sub(r' \([^(]*\)$', '', re.sub(r'^\d+ ', '', deck[1][5:]))
            end = next((i for i, line in enumerate(deck) if line == '[sideboard]'), len(deck))
            start = 2 if fmt != 'Duel Commander' else 1
            decks[fmt][name].append({line.split(' ', 1)[1].split(' // ')[0] for line in deck[start:end] if line[0].isdigit()} - BASICS)
    lines = []
    for fmt, names in sorted(decks.items()):
        big = {name: found for name, found in names.items() if len(found) >= 8}
        share = {}
        for name, found in big.items():
            count = collections.Counter(c for deck in found for c in deck)
            share[name] = {c: n / len(found) for c, n in count.items() if n >= 0.05 * len(found)}
        common = collections.Counter()
        for cards_of in share.values():
            common.update(cards_of)
        for name in sorted(big):
            typical = {c: s ** 0.3 * math.log(len(big) / common[c]) for c, s in share[name].items()} if len(big) > 1 else {}
            most = max(typical.values(), default=0) or 1
            lines.append(f'={fmt}|{name}|{len(big[name])}')
            lines += [f'{c}|{round(100 * share[name][c])}|{max(0, round(100 * t / most))}'
                      for c, t in sorted(typical.items(), key=lambda x: (-x[1], x[0]))]
    return lines


def main(source, target, rules=None):
    found = []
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
        found.append((date, fmt, path, data))

    archetypes = {fmt: Archetypes(rules, fmt) for fmt in FORMATS.values()}
    names = {}
    for _, fmt, _, data in found:
        for deck in data['Decks'] or []:
            if fmt == 'Duel Commander':
                # the commanders are in the sideboard
                names[id(deck)] = ' + '.join(cards(deck, 'Sideboard')) or 'Duel Commander'
            else:
                names[id(deck)] = archetypes[fmt].learn(deck)
    ruled = sum(1 for n in names.values() if n)

    events = []
    for date, fmt, path, data in found:
        decks = []
        for i, deck in enumerate(data['Decks'] or []):
            name = names[id(deck)] or archetypes[fmt].guess(deck)
            decks.append(deck_lines(i + 1, deck, name, fmt == 'Duel Commander'))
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
        add('rival.txt', archetype_cards(events))
        for name in ('rival-cards.txt', 'ai-pilots.txt', 'more-combos.txt'):
            values = pathlib.Path(__file__).parent.parent / 'res/lists' / name
            if values.exists():
                add(name, values.read_text(encoding='utf-8').splitlines())
        for (fmt, month), lines in sorted(months.items()):
            add(f'{fmt}/{month}.txt', lines)
    print(f'{ruled} of {len(names)} decks named by a rule')
    print(f'{len(events)} tournaments, {sum(len(e[4]) for e in events)} decks, '
          f'{pathlib.Path(target).stat().st_size / 1e6:.1f} MB, up to {events[0][0]}')


if __name__ == '__main__':
    main(*sys.argv[1:])
