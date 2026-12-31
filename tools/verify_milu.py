"""Verify the staged Git tree or the Android build outputs from the project root."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET
import zipfile

UI = 'app/src/main/java/com/milu/music/ui'
GLASS = 'third_party/miuix/glass/src/'
BUILD = Path('app/build')
PACKAGE = 'com.milu.music'
VERSION_NAME = '2.3.0'
VERSION_CODE = '15'
ANDROID = '{http://schemas.android.com/apk/res/android}'
EXOPLAYER = 'androidx.media3:media3-exoplayer:1.12.0-rc01-melox'
MIUIX_VERSION = '0.9.5-rc08'
PROTECTED = {
    'third_party': '0807b4e75dfdbdc024ede20cb07b4af085743ec8',
    'app/libs': '5e87b857af28125db3f0c08048f3c9c6ab4e002d',
    UI + '/component/playback': '52964e8e703be080d95b1a7bc5f4cf132c499ea3',
    UI + '/navigation': '65a4012a9be205036699f3d0f8a17194508a80e0',
    UI + '/screen/playback': '582ce50ff397788edfacd39980b2746a0ecf33e7',
}
FORBIDDEN = re.compile(
    r'MeloX(Theme|App|SettingsDetailActivity|ProviderServicesActivity|NeteaseLoginActivity|'
    r'PlaybackService|FloatingLyricsService|IOSMiniPlayer|IOSNowPlayingSharedHost|PlayerTransitionSpec)'
    r'|KugouLogin[S]creen|MiuixPlayer[S]creen|旧版(页面|设置页)|打开完整[旧]版界面|音源服务[（]旧版）'
)


def check(ok, message):
    if not ok:
        raise SystemExit(message)


def git(*args):
    return subprocess.check_output(['git', *args]).decode('utf-8').strip()


def source(tree):
    tree = git('rev-parse', '--verify', tree + '^{tree}')
    for path, expected in PROTECTED.items():
        check(git('rev-parse', f'{tree}:{path}') == expected, f'Protected tree changed: {path}')
    files = git('ls-tree', '-r', '--name-only', '-z', tree).rstrip('\0').split('\0')
    check(not any(f.startswith('android/') for f in files), 'Unexpected legacy android/ tree')
    catalog = git('show', f'{tree}:gradle/libs.versions.toml')
    check(re.search(r'^miuix\s*=\s*"' + re.escape(MIUIX_VERSION) + r'"$', catalog, re.M),
          f'Expected Miuix version {MIUIX_VERSION}')
    for artifact in ('miuix-ui-android', 'miuix-glass-android'):
        path = f'third_party/miuix/maven/top/yukonga/miuix/kmp/{artifact}/{MIUIX_VERSION}/{artifact}-{MIUIX_VERSION}.pom'
        pom = git('show', f'{tree}:{path}')
        check(f'<version>{MIUIX_VERSION}</version>' in pom and f'<artifactId>{artifact}</artifactId>' in pom,
              f'Unexpected vendored Miuix POM: {path}')
    # Search the specified tree directly so a clean working copy cannot mask staged changes.
    pattern = FORBIDDEN.pattern
    for expression, paths in [(pattern, ['.']), (r'androidx[.]compose|@Composable', ['cloud-api', 'cloud-melox'])]:
        result = subprocess.run(['git', 'grep', '-IlE', expression, tree, '--', *paths])
        check(result.returncode == 1, 'Forbidden text detected or git grep failed')
    gradle = git('show', f'{tree}:app/build.gradle.kts')
    maven = 'third_party/miuix/maven/top/yukonga/miuix/kmp'
    for artifact in ('miuix-ui-android', 'miuix-glass-android'):
        path = f'{maven}/{artifact}/{MIUIX_VERSION}/{artifact}-{MIUIX_VERSION}.pom'
        check(path in files, f'Missing vendored Miuix artifact: {path}')
    for group, count in [('com', 33), ('top/yukonga/miuix/kmp/upstream/glass', 18)]:
        directory = GLASS + group
        check(f'"../{directory}"' in gradle, f'Missing glass source set: {group}')
        check(sum(f.startswith(directory + '/') and f.endswith('.kt') for f in files) == count,
              f'Glass source count changed: {group}')
    nav = git('show', f'{tree}:{UI}/AppNavigation.kt')
    for index, name in enumerate(['HOME_TAB_INDEX', 'SONGS_TAB_INDEX', 'LIBRARY_TAB_INDEX',
                                  'SETTINGS_TAB_INDEX', 'ROOT_TAB_COUNT']):
        check(re.search(rf'const val {name} = {index}\b', nav), f'Unexpected tab: {name}')
    app = git('show', f'{tree}:{UI}/MeloxApp.kt')
    check(not re.search(r'AppRoute\.BACKUP\s*->\s*Unit|currentRoute\s*=\s*AppRoute\.BACKUP', app),
          'Unavailable backup route')
    check('alias(libs.plugins.kotlin.serialization)' in gradle, 'Missing serialization compiler')
    print(f'Source OK: {tree}, {len(files)} paths, four tabs, glass 33+18, protected trees intact')


def manifest(path, packaged=False, release=False):
    xml = path.read_text(encoding='utf-8')
    check(not FORBIDDEN.search(xml), 'Forbidden manifest entry')
    root = ET.fromstring(xml)
    package = root.get('package')
    expected = PACKAGE if release else PACKAGE + '.online.dev'
    check(package == expected, f'Unexpected package: {package}')
    if release:
        check(root.find('application').get(ANDROID + 'debuggable', 'false') == 'false', 'Debuggable release')
        check(root.get(ANDROID + 'versionCode') == VERSION_CODE, 'Release version code mismatch')
    if packaged:
        check(root.get(ANDROID + 'versionName') == VERSION_NAME, 'Version mismatch')
    permissions = {p.get(ANDROID + 'name') for p in root if p.tag.startswith('uses-permission')}
    check(not permissions.intersection({'android.permission.READ_MEDIA_AUDIO', 'android.permission.READ_EXTERNAL_STORAGE'}),
          'Unexpected local audio permissions')
    metadata = {m.get(ANDROID + 'name'): m for m in root.findall('application/meta-data')}
    check('lyricon_module' in metadata and metadata['lyricon_module'].get(ANDROID + 'value') == 'true'
          and 'lyricon_module_tags' in metadata, 'Missing Lyricon provider declaration')
    launchers, players = [], []
    for node in root.find('application'):
        if node.tag not in ('activity', 'activity-alias', 'service'):
            continue
        name = node.get(ANDROID + 'name')
        if name.startswith('.'):
            name = package + name
        media = 'mediaPlayback' in node.get(ANDROID + 'foregroundServiceType', '').split('|')
        for intent in node.findall('intent-filter'):
            actions = {a.get(ANDROID + 'name') for a in intent.findall('action')}
            categories = {c.get(ANDROID + 'name') for c in intent.findall('category')}
            if actions & {'android.intent.action.VIEW', 'android.intent.action.SEND', 'android.intent.action.SEND_MULTIPLE'}:
                data = intent.findall('data')
                if any(d.get(ANDROID + 'mimeType', '').startswith('audio/') for d in data):
                    # Media3's validation activity is only callable by privileged Bluetooth clients.
                    bluetooth_validation = (
                        node.tag == 'activity' and name == 'androidx.media3.session.BluetoothValidationActivity'
                        and node.get(ANDROID + 'permission') == 'android.permission.BLUETOOTH_PRIVILEGED'
                        and actions == {'android.intent.action.VIEW'} and not categories
                        and {(k, v) for d in data for k, v in d.attrib.items()} == {
                            (ANDROID + 'scheme', 'content'), (ANDROID + 'host', 'media'),
                            (ANDROID + 'pathPrefix', '/internal/audio/media/'), (ANDROID + 'mimeType', 'audio/*'),
                        }
                    )
                    check(bluetooth_validation, f'Unexpected external audio intent on {node.tag} {name}: {sorted(actions)}')
            if 'android.intent.action.MAIN' in actions and 'android.intent.category.LAUNCHER' in categories:
                launchers.append((node.tag, name))
            media |= bool(actions & {'androidx.media3.session.MediaSessionService',
                                     'androidx.media3.session.MediaLibraryService',
                                     'android.media.browse.MediaBrowserService'})
        if node.tag == 'service' and (media or name.endswith('PlaybackService')):
            players.append(name)
    check(launchers == [('activity', PACKAGE + '.MainActivity')], f'Unexpected launchers: {launchers}')
    check(players == [PACKAGE + '.playback.PlaybackService'], f'Unexpected playback services: {players}')
    print(f'{path.name}: {package}, {launchers[0][1]}, {players[0]}')


def merged(dependencies):
    report = dependencies.read_text(encoding='utf-8')
    check(re.search('^' + re.escape(EXOPLAYER) + r'(?=\s|$)(?![ \t]+->)', report, re.M),
          'Selected ExoPlayer is not the patched version')
    print('Selected', EXOPLAYER)
    paths = list((BUILD / 'intermediates/merged_manifest/debug').rglob('AndroidManifest.xml'))
    check(len(paths) == 1, f'Expected one merged debug manifest, found {paths}')
    manifest(paths[0])


def apk(file, printed_manifest, release=False):
    sha = os.environ['GITHUB_SHA']
    branch = os.environ['GITHUB_REF_NAME']
    variant = 'release' if release else 'debug'
    expected = (f'MiluMiuix-{sha[:7]}-arm64-v8a-release.apk' if release else
                f'MiluMiuix-{branch.split("/")[-1]}-{sha[:7]}-debug.apk')
    check(file.name == expected, 'APK name mismatch')
    manifest(printed_manifest, packaged=True, release=release)
    with zipfile.ZipFile(file) as archive:
        abis = {p.split('/')[1] for p in archive.namelist() if p.startswith('lib/') and p.endswith('.so')}
        check(abis == {'arm64-v8a'}, f'Unexpected ABIs: {abis}')
    configs = [p for p in (BUILD / 'generated').rglob('com/milu/music/BuildConfig.java') if variant in p.parts]
    check(len(configs) == 1, f'Expected one generated {variant} BuildConfig, found {configs}')
    fields = dict(re.findall(r'String (\w+) = "([^"]+)";', configs[0].read_text(encoding='utf-8')))
    for field, expected in [('GIT_SHA', sha), ('GIT_BRANCH', branch), ('BUILD_TYPE', variant)]:
        check(fields.get(field) == expected, f'BuildConfig mismatch: {field}')
    print(branch, sha, fields['BUILD_TIME'], fields['BUILD_TYPE'], fields['VERSION_NAME'], 'arm64-v8a')
    print('APK SHA-256', hashlib.sha256(file.read_bytes()).hexdigest(), file.name)
    for module in ('app', 'cloud-melox'):
        folder = Path(module) / 'build/test-results/testDebugUnitTest'
        results = [ET.parse(path).getroot() for path in folder.glob('TEST-*.xml')]
        check(results, f'Missing unit test reports for {module}')
        print('JUnit', module, {key: sum(int(suite.get(key, '0')) for suite in results)
                               for key in ('tests', 'skipped', 'failures', 'errors')})


def headless(dependencies):
    report = dependencies.read_text(encoding='utf-8')
    check('debugRuntimeClasspath' in report and 'FAILED' not in report, 'Incomplete dependency report')
    check(not re.search(r'androidx\.(compose|activity|fragment|appcompat)|top\.yukonga\.miuix', report),
          f'UI dependency in {dependencies.stem}')
    print('No UI dependencies:', dependencies.stem)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest='command', required=True)
    commands.add_parser('source').add_argument('--tree', default='HEAD')
    commands.add_parser('merged').add_argument('--dependencies', type=Path, required=True)
    commands.add_parser('headless').add_argument('--dependencies', type=Path, required=True)
    packaged = commands.add_parser('apk')
    packaged.add_argument('--release', action='store_true')
    packaged.add_argument('--file', type=Path, required=True)
    packaged.add_argument('--manifest', type=Path, required=True)
    args = parser.parse_args()
    if args.command == 'source':
        source(args.tree)
    elif args.command == 'merged':
        merged(args.dependencies)
    elif args.command == 'headless':
        headless(args.dependencies)
    else:
        apk(args.file, args.manifest, args.release)
