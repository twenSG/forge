"""Makes the Android app of this fork from the original one, only in the build: run it in the main folder.

The app gets its own name and identity, so that it can be installed next to the original Forge. It gets its
updates and its data from the "android" release of this fork, and not from the original project.
usage: prepare.py <owner/repository>
"""
import re
import sys

PACKAGE = 'forge.app.thor'


def edit(path, *changes):
    with open(path, encoding='utf-8') as f:
        text = f.read()
    for old, new in changes:
        text, count = re.subn(old, lambda _: new, text, flags=re.S)
        if count == 0:
            sys.exit(f'{path} has changed, cannot find: {old}')
    with open(path, 'w', encoding='utf-8') as f:
        f.write(text)


edit('forge-gui/src/main/java/forge/localinstance/properties/ForgeConstants.java',
     (r'GITHUB_FORGE_URL \+ "releases/download/daily-snapshots/"', f'"https://github.com/{sys.argv[1]}/releases/download/android/"'))
edit('forge-gui-android/src/main/AndroidManifest.xml',
     (r'package="forge\.app"', f'package="{PACKAGE}"'),
     (r'android:name="\.Launcher"', 'android:name="forge.app.Launcher"'),
     (r'android:name="\.Main"', 'android:name="forge.app.Main"'),
     (r'authorities="\.Sentry', f'authorities="{PACKAGE}.Sentry'),
     (r'com\.mydomain\.publicfileprovider', f'{PACKAGE}.files'))
edit('forge-gui-android/src/forge/app/Main.java',
     (r'com\.mydomain\.publicfileprovider', f'{PACKAGE}.files'),
     # landscape, unless the player changes it in the settings
     (r'return \(configuration\.screenLayout', 'return true || (configuration.screenLayout'),
     (r'RES_PKG_FALLBACK = "forge\.app"', f'RES_PKG_FALLBACK = "{PACKAGE}"'))
edit('forge-gui-android/res/values/strings.xml', (r'<string name="app_name">Forge</string>', '<string name="app_name">Forge Thor</string>'))
# the original project has a secret key; this one uses the debug key of the signer, which is the same in each build
edit('forge-gui-android/pom.xml', (r'<argument>--ks</argument>.*?(?=<argument>--debug</argument>)', ''))
# a second version on the same day counts too
edit('forge-gui-mobile/src/forge/assets/AssetsDownloader.java', (r'getElapsedHours\(buildTimeStamp, snapsTimestamp\) > 23', 'getElapsedHours(buildTimeStamp, snapsTimestamp) > 0'))
