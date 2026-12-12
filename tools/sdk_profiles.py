"""Build independently switchable package + host rules from documented SDK presence.

A package-version record is evidence of the SDK, not a delivery test. The exit
selectors themselves come from separately reviewed public control trees.
"""
import json
import re
from pathlib import Path

DIRECTORY = Path(__file__).resolve().parents[1] / 'vendor' / 'gkd-splash-reference'
SOURCE = 'https://zenodo.org/records/20315589'
PROFILES = {
    'admob': (
        'Google AdMob', 'com.google.android.gms.ads.AdActivity',
        'ImageButton[desc="Interstitial close button"][clickable=true][childCount=0]',
        '17058992'
    ),
}


def sdk_profiles(compile_selector, index=DIRECTORY / 'sdk-coverage.json'):
    records = json.loads(index.read_bytes())
    output = []
    seen = set()
    for record in records:
        package, name, code, sdk, number, digest = record
        if ((package, sdk) in seen or not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+',package)
                or not re.fullmatch('[0-9a-f]{64}', digest) or not number or not name or not str(code).isdigit()):
            raise ValueError('Invalid package evidence: ' + package)
        seen.add((package, sdk))
        family, host, button, sample = PROFILES[sdk]
        target = compile_selector(button)
        if not target:
            raise ValueError('Invalid SDK exit selector')
        output.append(dict(package=package, name=name, group=family+' · 插屏候选', groupKey=361,
                           ruleIndex=0, activityIds=[host], exactActivity=True, selector=button,
                           targetSelector=target, required=[], maxPerVisit=2, evidence='sdk-profile',
                           sdk=sdk, snapshots=[SOURCE], reference=dict(versionCode=str(code),
                           sourceRecord=number, sdkControl=sample)))
    return output
