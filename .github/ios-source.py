"""Writes files/source.json: with it SideStore and AltStore on the iPhone show and install a new version of the app.
usage: ios-source.py <tag of the release page>"""
import datetime, hashlib, json, os, plistlib, re, sys, zipfile

NAME = 'Forge-Rival-iPhone-unsigned.ipa'
page = 'https://github.com/' + os.environ.get('GH_REPO', 'twenSG/forge-rival') + '/releases/'
with zipfile.ZipFile('files/' + NAME) as ipa:
    info = plistlib.loads(ipa.read(next(n for n in ipa.namelist() if re.fullmatch(r'Payload/[^/]+\\.app/Info\\.plist', n))))
with open('files/' + NAME, 'rb') as f:
    data = f.read()
with open('.github/whats-new.md', encoding='utf-8') as f:
    news = f.read().replace('**', '')
build = info['CFBundleVersion']
made = datetime.datetime.fromtimestamp(int(build) if int(build) > 1000000 else os.path.getmtime('files/' + NAME), datetime.timezone.utc)
version = {'version': info['CFBundleShortVersionString'], 'buildVersion': build, 'date': made.strftime('%Y-%m-%dT%H:%M:%SZ'), 'localizedDescription': news,
           'downloadURL': page + 'download/' + sys.argv[1] + '/' + NAME, 'size': len(data), 'sha256': hashlib.sha256(data).hexdigest(),
           'minOSVersion': info.get('MinimumOSVersion', '15.0')}
app = {'name': 'Forge Rival', 'bundleIdentifier': info['CFBundleIdentifier'], 'developerName': 'twenSG', 'subtitle': 'Play Magic against the AI Rival',
       'localizedDescription': 'A changed version of Forge (github.com/Card-Forge/forge), not made by the Forge project.', 'category': 'games',
       'iconURL': 'https://github.com/twenSG.png', 'versions': [version],
       'appPermissions': {'entitlements': [], 'privacy': {k: v for k, v in info.items() if k.endswith('UsageDescription')}}}
with open('files/source.json', 'w', encoding='utf-8') as f:
    json.dump({'name': 'Forge Rival', 'identifier': 'io.github.twensg.forge-rival', 'website': page + 'latest', 'apps': [app], 'news': []}, f, indent=1)
print('source.json', app['bundleIdentifier'], version['version'], build)
