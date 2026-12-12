"""Build native controls from the manually reviewed public sample index."""
import json
import re
from pathlib import Path

SAMPLES = Path(__file__).resolve().parents[1] / 'vendor/gkd-splash-reference/reviewed-350.json'


def reviewed_rules(kind, compile_selector, samples=SAMPLES, group=350):
    rows = []
    for item in json.loads(samples.read_bytes()):
        if item['kind'] != kind:
            continue
        pkg = item['package']
        selector = compile_selector(item['selector'])
        required = [compile_selector(condition) for condition in item['required']]
        if not selector or not all(required) or not re.fullmatch(r'[0-9a-f]{64}', item['sha256']):
            raise ValueError(f'Invalid scoped selector or evidence for {pkg}')
        target = selector['path'][selector['target']]
        if [[['clickable', '=', True]]] not in target['tests']:
            raise ValueError(f'Expected a native button in {pkg}')
        if not item['activity'] or not re.fullmatch(r'https://i\.gkd\.li/i/[0-9]+', item['snapshot']):
            raise ValueError(f'Missing public sample or activity in {pkg}')
        row = dict(package=pkg, name=item['name'], group=item['group'],
                   groupKey=group, ruleIndex=int(item['snapshot'].split('/')[-1]),
                   activityIds=[item['activity']], exactActivity=True,
                   selector=item['selector'], targetSelector=selector, required=required,
                   requiredSelectors=item['required'], snapshots=[item['snapshot']],
                   reference=dict(versionName=item['versionName'], snapshotSha256=item['sha256']))
        if kind == 'splash':
            # Anonymous SDK skip controls have an exact description and ad ancestry.
            sdk_label = '[desc="skip_button"]' in item['selector'] and 'ksad_splash_root_container' in item['selector']
            row.update(evidence='label' if sdk_label else 'structure', matchTime=10_000, requireClickable=True)
        else:
            row.update(evidence='reviewed-ad-path', maxPerVisit=1)
        rows.append(row)
    return rows
