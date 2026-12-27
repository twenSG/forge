"""Writes the Legacy decks with a 5-0 score of the last 60 days for FiveDuel.java, with the archetype names of MTGGoldfish.

usage: fiveDecks.py <checkout of modometa-mtgo-data> <file>
"""
import collections, datetime, glob, json, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../forge-gui/tools"))
from metaDecks import deck_lines

def q(d,x): return sum(k for n,k in d.items() if x in n)
def name(mb):
    L=lambda x:q(mb,x)
    if L('Doomsday')>=3: return 'Doomsday'
    if L('Sewer-veillance'): return 'Sewer-Cam Combo'
    if L('Hogaak'): return 'Hogaak Tempo'
    if L('Aluren')>=2: return 'Aluren'
    if L('Sneak Attack') and L('Show and Tell'): return 'Sneak and Show'
    if L('Mystic Forge') and L('Planar Nexus') or L('Mystic Forge')>=2: return 'Mystic Forge Combo'
    if L('Balustrade Spy') or L('Undercity Informer'): return 'Oops'
    if L('Golgari Grave-Troll')>=2 or L('Stinkweed Imp')>=3: return 'LED Dredge' if L("Lion's Eye")>=2 else 'Dredge other'
    if (L('Reanimate')+L('Exhume')+L('Animate Dead'))>=5: return 'Rakdos Reanimator' if L('Faithless Looting')+L('Badlands')>=2 and not L('Force of Will') else 'Reanimator'
    if L("Lion's Eye")>=3 and (L('Burning Wish') or L('Tendrils') or L('Echo of Eons') or L('Beseech')): return 'The EPIC Storm' if L('Burning Wish') and L('Echo of Eons') and L('Gamble') else 'Storm other'
    if L('Life from the Loam') and L('Exploration')>=2: return 'Lands'
    if L('Dark Depths') and L('Savannah') and not L('Force of Will'): return 'Selesnya Depths'
    if L('Glimpse of Nature') or L('Heritage Druid') or (L('Llanowar')and L('Craterhoof')) or L('Allosaurus Shepherd')>=2: return 'Elves'
    if L('Eldrazi Temple')>=3: return 'Eldrazi'
    if L('Up the Beanstalk')>=2 and not L('Yorion'): return 'Beanstalk Control'
    en=L('Guide of Souls')+L('Ocelot Pride')+L('Galvanic Discharge')+L('Ajani, Nacatl')
    if en>=8:
        r=L('Galvanic Discharge')+L('Plateau')+L('Arid Mesa')+L('Goblin Bombardment'); b=L('Scrubland')+L('Orcish Bowmasters')+L('Thoughtseize')+L('Badlands')
        if L('Galvanic Discharge') or L('Goblin Bombardment'): return 'Mardu Energy' if b>=2 else 'Boros Energy'
        return 'Energy other'
    if (L('Aether Vial')>=3 or L('Flickerwisp')) and L('Swords to Plowshares')+L('Karakas')>=3 and not L('Force of Will'): return 'Death and Taxes'
    if L('Force of Will')>=3 and L('Swords to Plowshares')>=2 and L('Daze')>=2: return 'Azorius Tempo'
    if L('Lightning Bolt')>=2 and L('Force of Will')>=3 and L('Daze')>=2: return 'Izzet Delver'
    return None

files = sorted(glob.glob(sys.argv[1] + '/Tournaments/MTGO/*/*/*/*egacy-league*.json'))
day = lambda f: datetime.date(*map(int, f.split('/')[-4:-1]))
last = day(files[-1]); count = collections.Counter()
with open(sys.argv[2], 'w') as out:
    for f in files:
        if (last - day(f)).days > 60: continue
        for d in json.load(open(f))['Decks']:
            if d['Result'] != '5-0': continue
            mb = collections.Counter()
            for c in d['Mainboard']: mb[c['CardName']] += c['Count']
            n = name(mb) or 'Other'; count[n] += 1
            out.write('\n'.join(['=%s|%s|%s' % (n, d['Player'].replace('|', ' '), day(f))] + deck_lines(1, d, n, False)) + '\n')
print('DECKS', sum(count.values()), dict(count))
