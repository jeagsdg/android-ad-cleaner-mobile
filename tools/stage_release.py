"""Compare a public main ZIP with this checkout and stage an explicitly reviewed release locally."""
import argparse
import base64
import hashlib
import json
import os
import io
import struct
import zlib
from pathlib import Path, PurePosixPath
import posixpath
import re
import subprocess
import sys
import tempfile
from urllib.parse import unquote, urlsplit
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
REPO = 'jeagsdg/android-ad-cleaner-mobile'
PREFIX = REPO.split('/')[1] + '-main/'
PARENT = '710d3704e60cebb48a57f1a82d7f9eec3104efe7'
BASE_HASH = 'e950411f092fada7de0f06d21f4e40eaf3ea77daba92a4999a256d78c2c44657'
BASE_TREE = '072d26700632f1b54e4163339cc553fbd29e3002'
BASE_FILES, HISTORY = 441, 34
BASE_VER, BASE_CODE = '4.0.1', 38
VER, CODE, RULE_VERSION = '5.0.0', 39, 10
OLD = f'0-update/ClearScreen-{BASE_VER}.apk'
RETIRED_SOURCES = ('app/src/network/java/app/clearscreen/VisualData.java',
                   'app/src/offline/java/app/clearscreen/VisualData.java')
MIRROR = f'0-update/ClearScreen-{VER}.apk'
APKS = (f'dist/ClearScreen-{VER}.apk', f'dist/ClearScreen-{VER}-offline.apk')
PREVIOUS_DELTA = '0-update/rules-delta-v38.json'
DELTA = '0-update/rules-delta-v39.json'
PREVIOUS_VISION = '0-update/exit-vision-v1.json'
VISION = '0-update/exit-vision-v2.json'
COMMUNITY = '0-update/community-v1.json'
VISION_ASSET = 'app/src/main/assets/exit-vision-v2.json'
COMMUNITY_ASSET = 'app/src/main/assets/community-v1.json'
LEGACY = {
    '0-update/rules.json': (1,3,19,21),
    '0-update/rules-v22.json': (1,5,22,22),
    '0-update/rules-delta-v2.json': (2,6,27,27),
    '0-update/rules-delta-v32.json': (2,7,32,32),
    '0-update/rules-delta-v37.json': (2,8,37,37),
    PREVIOUS_DELTA: (2,9,38,38),
}
ROUTES = {**LEGACY, DELTA: (2,RULE_VERSION,CODE,CODE)}
LEGACY_ROUTES = {*LEGACY, PREVIOUS_VISION, VISION, COMMUNITY}
IMMUTABLE = {*LEGACY_ROUTES, COMMUNITY_ASSET}
NEW_ROUTES = {DELTA}
MAX_SKIPPED = 4 * 1024 * 1024
MAX_ENTRIES = 128
MAX_APK_BYTES = 64 * 1024 * 1024
# Local unpack safety limit. Android streams only the beginning of the archive.
MAX_EXPANDED = 512 * 1024 * 1024
SUMS = 'dist/SHA256SUMS.txt'
PIN = '40d36629d9780396e88d286fa6f43771f8d663fbc0b9e9f951ad84c5153ddf4e'
SOURCE_DIRS = ('app/src', 'fixture/src', 'gradle/wrapper', 'docs', 'tools', 'vendor', '.github/workflows')
LOCAL_TOOLS = {'tools/github_auth_check.py', 'tools/download_emulator_image.py'}
ASSETS = ('splash-rules.json', 'popup-ad-rules.json')


def require(ok, message):
    if not ok:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def path_check(name):
    path = PurePosixPath(name)
    require(name and path.as_posix() == name and not path.is_absolute()
            and not {'..','.git','.local','.gradle','__pycache__','build'} & set(p.casefold() for p in path.parts)
            and not re.search(r'[\\:\x00-\x1f]|(?:^|/)(?:local\.properties|signing\.properties|\.env(?:\..*)?)$|\.(?:p12|pem|jks|keystore|key|pfx|log|zip)$',name,re.I)
            and not any(p.endswith((' ','.')) or re.fullmatch(r'(?i)(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?',p)
                        or re.search(r'[<>?"|*]',p) for p in path.parts), 'Unsafe or private path: '+name)
    require(len((PREFIX+name).encode('utf-16-le'))//2 < 260 and all(len(p.encode('utf8'))<=255 for p in path.parts),
            'Archive path too long: '+name)


def local(name):
    path_check(name)
    path = (ROOT / name).resolve()
    require(path == ROOT / name and path.is_relative_to(ROOT) and path.is_file(), f'Missing or unsafe source: {name}')
    return path


def check_screen(name, data):
    require(re.fullmatch(r'docs/screens/[\w.-]+\.png',name) and len(data)<=4*1024*1024
            and data[:8] == b'\x89PNG\r\n\x1a\n', 'Invalid screenshot: ' + name)
    pos = 8
    image = False
    while pos + 12 <= len(data):
        length = int.from_bytes(data[pos:pos+4],'big')
        kind = data[pos+4:pos+8]
        end = pos+8+length
        require(end+4 <= len(data) and zlib.crc32(data[pos+4:end]) == int.from_bytes(data[end:end+4],'big'),
                'Corrupt PNG: '+name)
        if pos == 8:
            require(kind == b'IHDR' and length == 13 and all(0<n<=16384 for n in struct.unpack('>II',data[pos+8:pos+16])),
                    'Invalid PNG dimensions: '+name)
        if kind == b'IDAT' and length:
            image = True
        if kind == b'IEND':
            require(image and not length and end+4 == len(data), 'Unexpected PNG content: '+name)
            return
        pos = end+4
    raise ValueError('Incomplete PNG: '+name)


def source_removals(root):
    """Only this exact, now-unused pair can be absent from the checkout."""
    absent=[]
    for name in RETIRED_SOURCES:
        path=root/name
        require(path.resolve()==path and not path.is_symlink(),'Linked retirement path: '+name)
        if not path.exists():absent.append(name)
    require(not absent or tuple(absent)==RETIRED_SOURCES,'Both obsolete VisualData sources must retire together')
    return absent


def allowed_removals(removals):
    require(removals in ([OLD],[OLD,*RETIRED_SOURCES]),'Only the active 4.0.1 mirror and the reviewed VisualData pair may retire')
    return removals


def review_paths(changes,removals):
    return sorted([*changes,*('DELETE '+n for n in allowed_removals(removals)[1:])])


def changed_sources(previous, extra):
    current_mirror = re.compile(r'0-update/ClearScreen-[\d.]+\.apk$')
    names = {item.filename[len(PREFIX):] for item in previous.infolist() if not item.is_dir()}
    require(all(item.filename.startswith(PREFIX) for item in previous.infolist()), 'Unexpected archive prefix')
    mirrors = {name for name in names if current_mirror.fullmatch(name)}
    require(len(mirrors) == 1, 'Expected exactly one previous APK mirror')
    known = {name for name in names if not name.startswith('dist/') and name not in mirrors}
    retired=source_removals(ROOT)
    require(set(retired)<=known,'Retirement path missing from baseline')
    paths = known.difference(retired)
    for folder in SOURCE_DIRS:
        for path in (ROOT / folder).rglob('*'):
            name = path.relative_to(ROOT).as_posix()
            if path.is_file() and name not in LOCAL_TOOLS and not {'build', '__pycache__'} & set(path.parts):
                paths.add(name)
    for name in extra:
        require(re.fullmatch(r'artifacts/[\w./-]+\.(?:json|jsonl|tsv|txt|md)', name)
                and '..' not in name.split('/'), f'Invalid extra evidence path: {name}')
    paths.update(extra)
    paths.update(NEW_ROUTES)
    changed = {}
    for name in sorted(paths):
        path_check(name)
        data = local(name).read_bytes()
        screenshot = name.startswith('docs/screens/') and name.endswith('.png')
        if screenshot:
            check_screen(name,data)
        if name not in known:
            require(screenshot or Path(name).suffix.lower() in {'.java', '.py', '.md', '.tsv', '.json', '.jsonl', '.yaml', '.yml',
                    '.html', '.xml', '.ps1', '.txt', '.properties', '.gradle', '.sh', '.js', '.csv'},
                    f'Review unexpected new file type: {name}')
        if name not in known or previous.read(PREFIX + name) != data:
            changed[name] = data
    return changed, mirrors.pop()


def checked_json(raw):
    def pairs(items):
        result = dict(items)
        require(len(result) == len(items), 'Duplicate JSON keys')
        return result
    def invalid(s):
        raise ValueError('Invalid JSON numeric constant: '+s)
    return json.loads(raw.decode('utf-8') if isinstance(raw,bytes) else raw,
                      object_pairs_hook=pairs,parse_constant=invalid)


def signed(data,spec):
    """Only a public certificate and encoded bytes are needed. Never signs a payload."""
    require(0 < len(data) <= 900*1024, 'Invalid rule envelope size')
    wrapper = checked_json(data)
    require(isinstance(wrapper,dict) and set(wrapper)=={'certificate','payload','signature'}, 'Invalid signed envelope')
    certificate,raw,proof = (base64.b64decode(wrapper[k],validate=True) for k in ('certificate','payload','signature'))
    require(sha(certificate)==PIN and len(certificate)<=8192 and 0<len(proof)<=1024,'Unexpected public certificate or proof')
    try:
        from cryptography import x509
        from cryptography.hazmat.primitives import hashes
        from cryptography.hazmat.primitives.asymmetric import padding
        from cryptography.exceptions import InvalidSignature
    except ImportError:
        # JDK 17 fallback only uses the unchanged public-verification entry point.
        helper=local('tools/SignRulePack.java')
        require(sha(helper.read_bytes())=='8b099f3499eeb9c2f32058abc7459b932c758f36fd9096a5bf4536794425ace2','Review changed public verification helper')
        java=Path(os.environ['JAVA_HOME'])/'bin/java' if os.environ.get('JAVA_HOME') else 'java'
        wire='\n'.join(wrapper[k] for k in ('certificate','payload','signature')).encode('ascii')
        subprocess.run([str(java),str(helper),'--verify',PIN],input=wire,check=True)
    else:
        try:
            x509.load_der_x509_certificate(certificate).public_key().verify(proof,raw,padding.PKCS1v15(),hashes.SHA256())
        except InvalidSignature as error:
            raise ValueError('Invalid rule signature') from error
    doc=checked_json(raw)
    expected={'package','schema','version','minVersionCode','maxVersionCode','splash','popup'}
    if spec[0] == 2:
        expected.add('baseHash')
    fields=('schema','version','minVersionCode','maxVersionCode')
    require(isinstance(doc,dict) and set(doc)==expected and doc['package']=='app.clearscreen'
            and all(type(doc[k]) is int for k in fields) and tuple(doc[k] for k in fields)==spec,
            'Wrong signed rule target, version or client range')
    return doc


def bundled_id(kind,row):
    fields=[row.get('selector',''),row.get('activityIds','')]
    identity='\n'.join(json.dumps(v,ensure_ascii=False,separators=(',',':')) if isinstance(v,list) else str(v)
                       for v in fields) + '\n' + str(row.get('groupKey','')) + ':' + str(row.get('ruleIndex',''))
    return kind[0]+':'+row['package']+':'+sha(identity.encode())[:32]


def scoped_row(kind,row,scopes):
    """Reject unfamiliar data and ambiguous bindings before the JVM decoder verifies semantics."""
    shared={'id','package','name','group','evidence','activityIds','exactActivity','targetSelector','required','sourceUrl'}
    fields=shared | ({'matchTime','requireClickable'} if kind=='splash' else {'matchTimeMs','maxPerVisit'})
    require(set(row) in (fields,fields|{'reference'}),'Missing or unknown inline rule fields')
    require(row['exactActivity'] is True and type(row['activityIds']) is list and 1<=len(row['activityIds'])<=4
            and all(isinstance(page,str) and page.startswith(row['package']+'.') for page in row['activityIds'])
            and row['evidence']==('label' if kind=='splash' else 'ad-close-label')
            and isinstance(row['sourceUrl'],str) and row['sourceUrl'].startswith('https://'), 'Invalid inline rule scope')
    if 'reference' in row:
        require(isinstance(row['reference'],dict) and set(row['reference'])=={'versionName'},'Invalid version reference')
    if kind=='splash':
        require(row['requireClickable'] is True and type(row['matchTime']) is int and 1<=row['matchTime']<=12000,'Invalid startup rule limits')
    else:
        require(type(row['maxPerVisit']) is int and 1<=row['maxPerVisit']<=3 and type(row['matchTimeMs']) is int
                and 1<=row['matchTimeMs']<=60000,'Invalid popup rule limits')

    def resource(selector,control):
        require(isinstance(selector,dict) and set(selector)=={'path','relations','target'}
                and type(selector['target']) is int and selector['target']==0 and selector['relations']==[]
                and type(selector['path']) is list and len(selector['path'])==1,'Invalid selector path')
        node=selector['path'][0]
        require(isinstance(node,dict) and set(node)=={'class','tests'} and isinstance(node['tests'],list),'Invalid selector node')
        tests={}
        for alternatives in node['tests']:
            require(type(alternatives) is list and len(alternatives)==1 and type(alternatives[0]) is list and len(alternatives[0])==1,
                    'Ambiguous selector tests')
            term=alternatives[0][0]
            require(type(term) is list and len(term)==3 and term[1]=='=' and isinstance(term[0],str),'Selector tests need equality')
            field='label' if term[0] in ('text','desc') else term[0]
            require(field not in tests,'Duplicate selector tests')
            tests[field]=term[2]
        required={'id','label'}|({'clickable','childCount'} if control else set())
        require(set(tests)==required and isinstance(tests['id'],str) and tests['id'].startswith(row['package']+':id/')
                and isinstance(tests['label'],str) and tests['label'].strip(),'Control and marker require distinct, named app resources')
        if control:
            require(tests['clickable'] is True and type(tests['childCount']) is int and tests['childCount']==0,
                    'Not a clickable leaf')
        return tests['id']
    target=resource(row['targetSelector'],True)
    require(type(row['required']) is list and len(row['required'])==1 and target!=resource(row['required'][0],False),
            'Missing independent ad marker')
    for page in row['activityIds']:
        scope=(kind,page,target)
        require(scope not in scopes,'Duplicate scoped target')
        scopes.add(scope)


def delta_rows(doc,catalogs):
    """Validate section boundaries and new row identity. The Android decoder enforces selector semantics."""
    require(len(catalogs)==2 and doc['baseHash']==''.join(sha(data) for data in catalogs),'Delta base differs from packaged catalogs')
    require(all(isinstance(doc[k],list) for k in ('splash','popup'))
            and 0 < len(doc['splash'])+len(doc['popup']) <= 4096,'Invalid rule count')
    seen=set()
    scopes=set()
    offset=0
    counts={}
    for kind,raw in zip(('splash','popup'),catalogs):
        base=checked_json(raw)['rules']
        identities={bundled_id(kind,row):row for row in base}
        require(len(identities)==len(base),'Duplicate base rule IDs')
        refs=0
        packages={}
        for item in doc[kind]:
            if type(item) is int:
                require(offset<=item<offset+len(base),'Delta index points outside '+kind)
                row=base[item-offset]
                key=bundled_id(kind,row)
                refs+=1
            else:
                require(isinstance(item,dict) and isinstance(item.get('package'),str), 'Invalid inline delta row')
                row=item
                if 'id' not in row:
                    key=bundled_id(kind,row)
                    require(identities.get(key)==row,'Unreviewed replacement of a packaged rule')
                else:
                    key=row['id']
                    require(isinstance(key,str) and (re.fullmatch(r'official:[a-z0-9-]{1,64}',key)
                            or key in identities and row['package']==identities[key]['package']), 'Invalid signed rule ID')
                    scoped_row(kind,row,scopes)
            require(key not in seen,'Duplicate delta rule ID')
            seen.add(key)
            pkg=row['package']
            packages[pkg]=packages.get(pkg,0)+1
            require(packages[pkg]<=32,'Too many scoped rules per application')
        counts[kind]=dict(base=len(base),references=refs,inline=len(doc[kind])-refs)
        offset+=len(base)
    return counts


def checked_assets(apk,read,include_sources=True,*,check_model=False):
    with ZipFile(apk) as archive:
        names=[f.filename for f in archive.infolist()]
        require(len(names)==len(set(names)), 'Duplicate APK entries')
        catalogs=[archive.read('assets/'+asset) for asset in ASSETS]
        if include_sources:
            for name in (*ASSETS,'community-v1.json'):
                require(archive.read('assets/'+name)==read('app/src/main/assets/'+name),'Packaged asset differs: '+name)
        if check_model:
            require(archive.read('assets/exit-vision-v2.json')==read(VISION_ASSET)==read(VISION),
                    'APK model differs from the release model')
        return catalogs


def check_routes(read, prior=False):
    def constant(name,field,want):
        source=read('app/src/main/java/app/clearscreen/'+name+'.java').decode('utf-8')
        require(re.search(r'\b'+field+r'\s*=\s*"'+re.escape(want)+r'"\s*[,;]',source),name+'.'+field+' disagrees with release')
    constant('RulePack','DELTA_PATH',PREVIOUS_DELTA if prior else DELTA)
    trivial=read(PREVIOUS_VISION)
    require(0<len(trivial)<=8192 and checked_json(trivial).get('schema')==1, 'Recognition v1 mismatch')
    model=read(VISION)
    require(8192<len(model)<1024*1024,'Recognition model size mismatch')
    version=checked_json(model).get('schema')
    require(type(version) is int and version==2,'Recognition model schema mismatch')
    constant('ExitNetwork','PATH',VISION)
    constant('ExitNetwork','PIN',sha(model))
    if not prior:
        require(model==read(VISION_ASSET),'Bundled recognition model differs from the pinned v2 file')
    data=read(COMMUNITY)
    require(data==read(COMMUNITY_ASSET) and 0<len(data)<=256*1024,'Community catalog size or mirror mismatch')
    community=checked_json(data)
    require(set(community)=={'schema','version','entries'} and type(community.get('schema')) is int and community['schema']==1
            and type(community.get('version')) is int and community['version']>0
            and type(community.get('entries')) is list and 0<len(community['entries'])<=256,'Invalid community catalog')
    ids=set()
    for row in community['entries']:
        require(isinstance(row,dict) and set(row)<={'id','name','version','author','description','issue','rule'}
                and isinstance(row.get('id'),str) and re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]{0,63}',row['id']) and row['id'] not in ids
                and type(row.get('version')) is int and row['version']>0 and isinstance(row.get('name'),str) and row['name'].strip()
                and ('issue' not in row or type(row['issue']) is int and row['issue']>0)
                and isinstance(row.get('rule'),dict) and set(row['rule'])=={'schemaVersion','rules'}
                and row['rule'].get('schemaVersion')==1 and type(row['rule']['rules']) is list and 1<=len(row['rule']['rules'])<=10,
                'Malformed unsigned community entry')
        ids.add(row['id'])
    return dict(visionV1Sha256=sha(trivial),modelBytes=len(model),modelSha256=sha(model),communityItems=len(ids),communitySha256=sha(data))


def early_routes(prior=False):
    return {'.update.json', OLD if prior else MIRROR, *LEGACY_ROUTES, *(set() if prior else NEW_ROUTES)}


def budget(sequence,prior=False):
    needed=early_routes(prior)
    before=0
    result={}
    for i,(name,size) in enumerate(sequence):
        if name in needed:
            require(i<MAX_ENTRIES and before<=MAX_SKIPPED, f'Legacy ZIP budget exceeded for {name}: index={i}, skipped={before}, excess={max(0,before-MAX_SKIPPED)}')
            needed.remove(name)
            result[name]={'index':i,'priorBytes':before,'headroomBytes':MAX_SKIPPED-before}
        before+=size
    require(not needed,'Missing early routes: '+str(sorted(needed)))
    return result


def archive_order(paths):
    names={''}
    for path in paths:
        names.add(path)
        names.update(str(p)+'/' for p in PurePosixPath(path).parents if str(p)!='.')
    return sorted(names,key=lambda name:name.encode('utf-8'))


def projected_budget(sizes,prior=False):
    require(sum(sizes.values())<=MAX_EXPANDED,'Archive exceeds local unpack limit')
    require(len({name.casefold() for name in sizes})==len(sizes),'Ambiguous paths when extracted on Windows')
    return budget(((name,sizes.get(name,0)) for name in archive_order(sizes)),prior)


def route_limits(prior=False):
    return {'.update.json':16384, OLD if prior else MIRROR:MAX_APK_BYTES,
            COMMUNITY:256*1024, PREVIOUS_VISION:8192, VISION:1024*1024,
            **{name:900*1024 for name in (LEGACY if prior else ROUTES)}}


def archive_budget(archive,prior=False):
    """Check physical local-header order, compressed offsets and the Android skip budget."""
    items=sorted(archive.infolist(),key=lambda entry:entry.header_offset)
    require(items and items[0].header_offset==0 and all(i.filename.startswith(PREFIX) for i in items),
            'Unexpected archive prefix or first entry')
    require(len({i.filename.casefold() for i in items})==len(items)
            and sum(i.file_size for i in items)<=MAX_EXPANDED,'Ambiguous or oversized archive')
    require(all(i.compress_type in (0,8) and not i.flag_bits & 1 for i in items),'Unsupported ZIP encoding')
    scan=budget(((i.filename[len(PREFIX):],i.file_size) for i in items),prior)
    limits=route_limits(prior)
    require(scan.keys()==limits.keys(),'Missing route read limit')
    for n,i in enumerate(items):
        path=i.filename[len(PREFIX):]
        if path not in limits:continue
        maximum=limits[path]
        # Up to and including data descriptors. Central-directory ordering is irrelevant.
        end=items[n+1].header_offset if n+1<len(items) else archive.start_dir
        compressed_limit=MAX_SKIPPED+2*1024*1024+maximum
        require(0<i.file_size<=maximum and end<=compressed_limit,
                f'Client ZIP read limit exceeded for {path}: size={i.file_size}, end={end}')
        scan[path].update(size=i.file_size,compressedEnd=end,compressedHeadroom=compressed_limit-end)
    return scan


def verify_package(apk,variant,previous,gradle):
    # Never execute scripts supplied by the candidate tree.
    checker=previous.read(PREFIX+'tools/verify_apk.py')
    require(sha(checker)=='56d7b785f8655d4e42d1f69f7fc09f8de3d9c9821615609cc466d392ed046a1c','APK verifier differs from pinned baseline')
    require(not sys.flags.optimize,'Run without Python -O')
    with tempfile.TemporaryDirectory() as temp:
        root=Path(temp)
        (root/'tools').mkdir()
        (root/'app').mkdir()
        (root/'tools/verify_apk.py').write_bytes(checker)
        (root/'app/build.gradle').write_bytes(gradle)
        env=os.environ.copy()
        env.pop('PYTHONOPTIMIZE',None)
        env['PYTHONUTF8']='1'
        if os.name=='nt':
            env.setdefault('ANDROID_HOME',str(Path(os.environ['LOCALAPPDATA'])/'Android/Sdk'))
        run=subprocess.run([sys.executable,'-B',str(root/'tools/verify_apk.py'),str(apk),'--variant',variant,
                            '--build-type','release','--expected-signer',PIN],check=True,capture_output=True,env=env)
        return run.stdout.decode('utf-8').splitlines()[0]


def build_inputs(root=None):
    root=(root or ROOT).resolve()
    names = ['settings.gradle', 'build.gradle', 'gradle.properties', 'app/build.gradle', 'fixture/build.gradle',
             'gradlew', 'gradlew.bat']
    for directory in ('app/src', 'fixture/src', 'gradle/wrapper'):
        names.extend(p.relative_to(root).as_posix() for p in (root / directory).rglob('*') if p.is_file())
    result={}
    for name in sorted(names):
        path_check(name)
        require((root/name).resolve()==root/name,'Linked build input: '+name)
        result[name]=sha((root/name).read_bytes())
    return result


def referenced_files(document, data):
    found = set()
    for href in re.findall(r'\]\(([^)\s]+)\)', data.decode('utf-8-sig')):
        url = urlsplit(href.strip('<>'))
        if url.scheme or url.netloc or not url.path:
            continue
        target = posixpath.normpath(posixpath.join(posixpath.dirname(document), unquote(url.path)))
        found.add(target)
    return found


def verify_metadata(raw,mirror):
    require(raw==mirror and len(raw)<=16384,'Update mirrors differ or exceed the client limit')
    info=checked_json(raw)
    require(set(info)=={'schema','versionName','versionCode','notes'} and type(info['schema']) is int and info['schema']==1
            and (info['versionName'],info['versionCode'])==(VER,CODE) and type(info['versionCode']) is int,
            'Incorrect application version or unexpected update fields')
    notes=info['notes']
    require(isinstance(notes,str) and notes.strip() and len(notes.encode('utf-16-le'))<=2400
            and not re.search(r'[\x00-\x08\x0b\x0c\x0e-\x1f\x7f-\x9f]',notes),'Invalid release notes')


def check_version(data,version=VER,code=CODE):
    text=data.decode('utf-8-sig')
    require(re.findall(r'''(?m)^\s*versionName\s+['"]([^'"]+)['"]\s*$''',text)==[version]
            and re.findall(r'(?m)^\s*versionCode\s+(\d+)\s*$',text)==[str(code)],'Gradle app version does not match release')


def check_base(archive):
    entries=archive.infolist()
    names={e.filename[len(PREFIX):] for e in entries if not e.is_dir()}
    require(len(names)==BASE_FILES==sum(not e.is_dir()for e in entries)
            and all(e.filename.startswith(PREFIX)for e in entries),'Unexpected 4.0.1 file count or prefix')
    require(archive.comment.decode('ascii')==PARENT,'Unexpected 4.0.1 public revision')
    require({n for n in names if n.startswith('0-update/')}==LEGACY_ROUTES|{OLD},'Unexpected baseline update directory')
    require(sum(n.startswith('dist/') and n.endswith('.apk')for n in names)==HISTORY,'Unexpected baseline APK count')
    check_version(archive.read(PREFIX+'app/build.gradle'),BASE_VER,BASE_CODE)


def stage(args, previous, changes, old_mirror):
    check_base(previous)
    approved=args.allowlist.read_bytes()
    raw_allow=approved.decode('utf-8-sig').splitlines()
    allow=set(raw_allow)
    removals=[old_mirror,*source_removals(ROOT)]
    expected=set(review_paths(changes,removals))
    require(len(allow)==len(raw_allow) and allow==expected,f'Changed paths differ from review or duplicated: {sorted(allow ^ expected)}')
    require({'update.json','.update.json','README.md','app/build.gradle',VISION_ASSET,*NEW_ROUTES}<=allow,'Missing release metadata')
    require(not IMMUTABLE & allow and old_mirror==OLD,'Historical route changed or wrong previous APK')
    require(not any(n.startswith('0-update/') and n not in NEW_ROUTES for n in changes),'Unexpected update route')
    for name in IMMUTABLE:
        require(local(name).read_bytes()==previous.read(PREFIX+name),'Historical bytes changed: '+name)
    verify_metadata(changes['update.json'],changes['.update.json'])
    check_version(changes['app/build.gradle'])
    require(local(OLD).read_bytes()==previous.read(PREFIX+OLD),'Prior local shortcut differs from published package')
    require(not any(p.is_file() and p.relative_to(ROOT).as_posix() not in {*LEGACY_ROUTES,OLD,DELTA}
                    for p in (ROOT/'0-update').rglob('*')),'Unexpected file under local 0-update/')
    # Local developer previews were never part of the public release history.
    # Only the verified archive and the two signed binaries supply APK bytes.
    published={i.filename[len(PREFIX):] for i in previous.infolist() if not i.is_dir()}
    require(not any(p.is_file() and not p.name.endswith('-preview.apk') and p.relative_to(ROOT).as_posix() not in published
                    for p in (ROOT/'dist').glob('*.apk')),'Unexpected local release APK in dist/')
    prior=checked_json(previous.read(PREFIX+'update.json'))
    require((prior['versionName'],prior['versionCode'])==(BASE_VER,BASE_CODE),'Not a 4.0.1 baseline')
    version,code=VER,CODE
    check_routes(lambda name:local(name).read_bytes())
    current_delta=signed(changes[DELTA],ROUTES[DELTA])
    require(current_delta['version']>signed(previous.read(PREFIX+PREVIOUS_DELTA),LEGACY[PREVIOUS_DELTA])['version'],
            'Signed feed must advance from v9')
    fingerprint = getattr(args,'build_hashes',None) or args.binaries/'build-source-hashes.json'
    source_receipt=fingerprint.read_bytes()
    frozen = checked_json(source_receipt)
    require(isinstance(frozen,dict) and bool(frozen) and all(isinstance(v,str) and re.fullmatch(r'[a-f0-9]{64}',v) for v in frozen.values()),
            'Invalid build-source-hashes.json')
    current_inputs = build_inputs()
    require(not (set(removals[1:]) & (frozen.keys() | current_inputs.keys())),
            'Retired source appears in the frozen build or working tree')
    drift = {n for n in frozen.keys() | current_inputs.keys() if frozen.get(n) != current_inputs.get(n)}
    tested = checked_json(args.verified_tests.read_bytes())['files'] if args.verified_tests else {}
    require(set(tested) == drift and all(n.startswith(('app/src/test/', 'app/src/networkTest/'))
            and n in current_inputs and current_inputs[n] == tested[n] for n in drift),
            f'Current inputs differ from signed source or verified JVM tests: {sorted(drift)}')
    entries = dict(changes)
    old_sums = previous.read(PREFIX + SUMS)
    for digest, filename in re.findall(rb'^([\da-f]{64})  ([^\r\n]+)', old_sums, re.M):
        require(sha(local('dist/' + filename.decode()).read_bytes()).encode() == digest, 'Historical APK differs')
    endline = b'\r\n' if b'\r\n' in old_sums else b'\n'
    added = b''
    old_files={i.filename[len(PREFIX):] for i in previous.infolist() if i.filename.endswith('.apk') and i.filename.startswith(PREFIX+'dist/')}
    old_names=re.findall(rb'^([a-f0-9]{64})  ([^\r\n]+)',old_sums,re.M)
    require(len(old_files)==len(old_names)==HISTORY and old_files=={'dist/'+n.decode() for _,n in old_names},'Historical APK list incomplete')
    for variant,suffix in [('full',''),('offline','-offline')]:
        filename=f'ClearScreen-{version}{suffix}.apk'
        apk=args.binaries/filename
        require(apk.is_file() and 0<apk.stat().st_size<=64*1024*1024,'Invalid APK size: '+filename)
        data=apk.read_bytes()
        summary=verify_package(apk,variant,previous,changes['app/build.gradle'])
        require(f'PASS: {variant} release, app.clearscreen {version} ({code}),' in summary and PIN in summary,'Wrong signed package: '+filename)
        require(sha(apk.read_bytes())==sha(data),'APK changed during verification')
        catalogs=checked_assets(io.BytesIO(data),lambda key:local(key).read_bytes(),check_model=True)
        delta_rows(current_delta,catalogs)
        entries['dist/'+filename]=data
        if variant=='full':
            entries[MIRROR]=data
        added+=f'{sha(data)}  {filename}'.encode()+endline
    require(entries[APKS[0]]!=entries[APKS[1]], 'Full and offline APKs must differ')
    rule_version=current_delta['version']
    sizes={i.filename[len(PREFIX):]:i.file_size for i in previous.infolist() if not i.is_dir()}
    for name in removals:sizes.pop(name)
    sizes.update({name:len(data) for name,data in entries.items()})
    scan=projected_budget(sizes)
    cert_line = endline + b'Release certificate SHA-256: ' + PIN.encode()
    require(old_sums.count(cert_line) == 1, 'Corrupt previous checksum list')
    entries[SUMS] = old_sums.replace(cert_line, added + cert_line)
    require(local(SUMS).read_bytes() in (old_sums, entries[SUMS]), 'Checksum file has independent changes')
    published = {i.filename[len(PREFIX):].rstrip('/') for i in previous.infolist()} | entries.keys()
    published.difference_update(removals)
    published.update(str(parent) for name in entries for parent in PurePosixPath(name).parents)
    for name, data in changes.items():
        if name.endswith('.md'):
            old = previous.read(PREFIX + name) if PREFIX + name in previous.namelist() else b''
            links=referenced_files(name,data)
            require(not links.intersection(removals),'Document still points at a retired file: '+name)
            missing = links - referenced_files(name, old) - published
            require(not missing, f'New links in {name} will be missing from the release: {sorted(missing)}')
    # A post-allowlist check catches a parallel edit between verification and packaging.
    require(changed_sources(previous,args.evidence)[0]==changes and build_inputs()==current_inputs and approved==args.allowlist.read_bytes()
            and fingerprint.read_bytes()==source_receipt
            and all((args.binaries/Path(n).name).read_bytes()==entries[n]for n in APKS),
            'Project was modified during local staging')
    out = args.output.resolve()
    require(not out.exists() and not out.is_relative_to(ROOT), 'Use a new staging directory outside the project')
    out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out.parent) as temp:
        pending = Path(temp) / 'stage'
        records = []
        for path, data in sorted(entries.items()):
            target = pending / 'payload' / path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
            records.append(dict(path=path, size=len(data), sha256=sha(data),
                                sha=hashlib.sha1(b'blob ' + str(len(data)).encode() + b'\0' + data).hexdigest()))
        manifest = dict(repository=REPO, parent=args.parent, versionName=version, versionCode=code, ruleVersion=rule_version,
                        removals=removals, verifiedJvmTestChanges=tested, files=records, scan=scan,
                        reviewedPaths=sorted(allow), allowlistSha256=sha(approved), buildSourceSha256=sha(source_receipt),
                        baseArchiveSha256=BASE_HASH, baseTree=BASE_TREE)
        (pending/'build-source-hashes.json').write_bytes(source_receipt)
        (pending/'allowlist.txt').write_bytes(approved)
        (pending / 'manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        pending.rename(out)
    print(f'Staged {len(records)} files, one superseded mirror, {len(removals)-1} retired sources, parent {args.parent}.')


def verify_archive(previous,candidate,manifest):
    check_base(previous)
    plan=checked_json(manifest.read_bytes())
    require((plan['repository'],plan['parent'],plan['versionName'],plan['versionCode'],plan['ruleVersion'])
            ==(REPO,PARENT,VER,CODE,RULE_VERSION) and previous.comment.decode()==PARENT,'Wrong archive parent or version')
    removals=allowed_removals(plan['removals'])
    staged={row['path']:row for row in plan['files']}
    require(len(staged)==len(plan['files']) and not (set(staged)&(IMMUTABLE|set(removals))),'Duplicate or historical staging path')
    require(plan['reviewedPaths']==review_paths(set(staged)-{MIRROR,SUMS,*APKS},removals),'Unreviewed archive changes')
    require({'.update.json','update.json','app/build.gradle',VISION_ASSET,*NEW_ROUTES,MIRROR,SUMS,*APKS}<=set(staged),
            'Incomplete release manifest')
    require(not any(name.startswith('dist/') and name not in {*APKS,SUMS} for name in staged),'Unexpected distribution file')
    require(not any(name.startswith('0-update/') and name not in {*NEW_ROUTES,MIRROR} for name in staged),'Unexpected update file')
    baseline={i.filename[len(PREFIX):] for i in previous.infolist() if not i.is_dir()}
    wanted=baseline.difference(plan['removals']).union(staged)
    all_items=candidate.infolist()
    require(len(set(item.filename for item in all_items))==len(all_items)
            and all(item.filename.startswith(PREFIX) for item in all_items),'Duplicate entries or incorrect prefix')
    contents={item.filename[len(PREFIX):]:item for item in all_items if not item.is_dir()}
    require(set(contents)==wanted,'Unexpected publication tree')
    scan=archive_budget(candidate)
    for name,item in contents.items():
        path_check(name)
        data=candidate.read(item)
        mode=item.external_attr>>16
        expected=previous.getinfo(PREFIX+name).external_attr>>16 if name in baseline else 0o100644
        require(mode in (0,0o100644,0o100755) and (mode or 0o100644)==(expected or 0o100644),'Changed archive file mode: '+name)
        if name in staged:
            require(len(data)==staged[name]['size'] and sha(data)==staged[name]['sha256'],'Published bytes differ: '+name)
        else:
            require(data==previous.read(PREFIX+name),'Unexpected change to public file: '+name)
    print(f'Archive matches {len(contents)} files. All {len(scan)} update routes fit the client search budget.')
    return scan


def main():
    global ROOT
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--project-root',type=Path,help='Use this project when running the tool from a separate local review directory')
    p.add_argument('--previous-archive', type=Path)
    p.add_argument('--parent', help='Commit SHA of the previous public main archive')
    p.add_argument('--evidence', action='append', default=[], help='Additional reviewed artifact path')
    p.add_argument('--allowlist', type=Path)
    p.add_argument('--binaries', type=Path)
    p.add_argument('--build-hashes', type=Path, help='Unmodified SHA-256 inventory from the actual frozen build')
    p.add_argument('--verified-tests', type=Path, help='Receipt with exact files/hashes for separately tested JVM-only changes')
    p.add_argument('--output', type=Path)
    p.add_argument('--verify-archive', type=Path, help='Verify a staged git archive or downloaded public ZIP')
    p.add_argument('--manifest', type=Path, help='Manifest from a local stage')
    p.add_argument('--fingerprint', action='store_true', help='Print build input SHA-256 inventory')
    p.add_argument('--fingerprint-root', type=Path, help='Read the build inventory from a frozen checkout')
    args = p.parse_args()
    if args.project_root: ROOT=args.project_root.resolve()
    if args.fingerprint:
        print(json.dumps(build_inputs((args.fingerprint_root or ROOT).resolve()), indent=2))
        return
    if not args.previous_archive or not args.parent or not re.fullmatch(r'[\da-f]{40}', args.parent):
        p.error('--previous-archive and a full --parent commit are required')
    require(args.parent==PARENT and sha(args.previous_archive.read_bytes())==BASE_HASH,'Pinned public baseline differs')
    with ZipFile(args.previous_archive) as prev:
        check_base(prev)
        if args.verify_archive:
            if not args.manifest:
                p.error('--verify-archive requires --manifest')
            with ZipFile(args.verify_archive) as candidate:
                verify_archive(prev, candidate, args.manifest)
            return
        changes, old = changed_sources(prev, args.evidence)
        if not (args.allowlist or args.binaries or args.output):
            print('\n'.join(review_paths(changes,[old,*source_removals(ROOT)])))
            return
        if not (args.allowlist and args.binaries and args.output):
            p.error('staging requires --allowlist, --binaries and --output')
        stage(args, prev, changes, old)


if __name__ == '__main__':
    main()
