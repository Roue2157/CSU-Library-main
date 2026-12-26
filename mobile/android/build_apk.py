"""Offline Android build using Android Studio's bundled Kotlin compiler and SDK."""
import argparse
import io
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import zipfile
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parent
MAIN = ROOT / 'app/src/main'
LOCAL = ROOT.parent / '.android-local'
STUDIO = Path(os.environ.get('STUDIO_HOME', r'D:\Android\Android Studio'))
JDK = Path(os.environ.get('JAVA_HOME', STUDIO / 'jbr'))
SDK = Path(os.environ.get('ANDROID_HOME', r'D:\Android\SDK'))
KT = Path(os.environ.get('KOTLIN_HOME', STUDIO / 'plugins/Kotlin/kotlinc'))
BT = SDK / 'build-tools/36.1.0'
PLATFORM = SDK / 'platforms/android-36/android.jar'
LIB = KT / 'lib/kotlin-stdlib.jar'
OUT = ROOT / 'build/offline'
APK = ROOT.parent / 'dist/SeatNote-0.8.0.apk'
EXT = '.exe' if os.name == 'nt' else ''
JAVA = JDK / ('bin/java' + EXT)
AAPT = BT / ('aapt2' + EXT)
PACKAGE = 'cn.seatnote.local'


def run(*args, **kw):
    subprocess.run([str(a) for a in args], check=True, cwd=ROOT, **kw)


def compile_kt(sources, dest, *cp):
    run(JAVA, '-Xmx1400m', '-Dkotlin.home=' + str(KT), '-cp', KT / 'lib/*',
        'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-jvm-target', '17', '-no-reflect',
        '-no-stdlib', '-classpath', os.pathsep.join(map(str, (LIB, *cp))),
        *sources, '-d', dest)


def test():
    print('Testing schedules, booking decisions, origin policy and seats', flush=True)
    tests = OUT / 'unit.jar'
    source = MAIN / 'java/cn/seatnote/local'
    compile_kt([source / 'Plan.kt', source / 'Booking.kt', source / 'LoginPlan.kt', ROOT / 'test/PlanTest.kt'], tests)
    run(JAVA, '-cp', os.pathsep.join([str(tests), str(LIB)]), 'PlanTestKt')


def webkit():
    # For the offline build use the same AndroidX AAR as the Gradle project.
    cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle'))
    modules = cache / 'caches/modules-2/files-2.1'
    libs = []
    for group, name, version in (('androidx.webkit', 'webkit', '1.14.0'),
                                  ('androidx.core', 'core', '1.17.0')):
        archive = next((modules / group / name / version).glob('*/*.aar'), None)
        if archive is None:
            raise FileNotFoundError(f'Missing {group}:{name}:{version}, build with Gradle instead')
        jar = OUT / (name + '.jar')
        with zipfile.ZipFile(archive) as aar:
            contents = aar.read('classes.jar')
            if name == 'core':
                # Pair is the only runtime class referenced by WebKit from AndroidX Core.
                with zipfile.ZipFile(io.BytesIO(contents)) as core, zipfile.ZipFile(jar, 'w') as small:
                    cls = 'androidx/core/util/Pair.class'
                    small.writestr(cls, core.read(cls))
            else:
                jar.write_bytes(contents)
            for path in aar.namelist():
                if path.endswith('/LICENSE.txt'):
                    (OUT / 'assets' / (name + '-LICENSE.txt')).write_bytes(aar.read(path))
        libs.append(jar)
    return libs


def build():
    print('Building resources', flush=True)
    # The packaged manifest normally gets its namespace and version from Gradle.
    manifest = ElementTree.parse(MAIN / 'AndroidManifest.xml')
    manifest.getroot().set('package', PACKAGE)
    ElementTree.register_namespace('android', 'http://schemas.android.com/apk/res/android')
    manifest.write(OUT / 'AndroidManifest.xml', encoding='utf-8', xml_declaration=True)
    for name in ('gen', 'res-classes', 'assets', 'dex'):
        (OUT / name).mkdir(exist_ok=True)
    for asset in ('seat_view.js', 'seat_booking.js', 'login_check.js', 'reservation_check.js'):
        shutil.copyfile(ROOT.parent / asset, OUT / 'assets' / asset)
    libraries = webkit()
    run(AAPT, 'compile', '--dir', MAIN / 'res', '-o', OUT / 'resources.zip')
    run(AAPT, 'link', '-I', PLATFORM, '--manifest', OUT / 'AndroidManifest.xml',
        '--min-sdk-version', '26', '--target-sdk-version', '36', '--version-code', '8',
        '--version-name', '0.8.0', '-A', OUT / 'assets', '--java', OUT / 'gen',
        '-o', OUT / 'base.apk', OUT / 'resources.zip')
    run(JDK / ('bin/javac' + EXT), '--release', '17', '-d', OUT / 'res-classes',
        OUT / 'gen/cn/seatnote/local/R.java')
    print('Compiling native Kotlin activities and booking service', flush=True)
    compile_kt(sorted((MAIN / 'java').rglob('*.kt')), OUT / 'main.jar',
               PLATFORM, OUT / 'res-classes', *libraries)
    print('Converting bytecode and aligning APK', flush=True)
    run(JAVA, '-Xmx1600m', '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8',
        '--min-api', '26', '--release', '--lib', PLATFORM, '--output', OUT / 'dex',
        OUT / 'main.jar', LIB, KT / 'lib/annotations-13.0.jar', *libraries,
        *sorted((OUT / 'res-classes').rglob('*.class')))
    shutil.copyfile(OUT / 'base.apk', OUT / 'compiled.apk')
    with zipfile.ZipFile(OUT / 'compiled.apk', 'a') as apk:
        for dex in (OUT / 'dex').glob('classes*.dex'):
            apk.write(dex, dex.name, compress_type=zipfile.ZIP_DEFLATED)
    run(BT / ('zipalign' + EXT), '-f', '4', OUT / 'compiled.apk', OUT / 'aligned.apk')
    print('Signing with a local test key and verifying signature', flush=True)
    key = LOCAL / 'seatnote-test.p12'
    password = LOCAL / 'test-key-pass'
    LOCAL.mkdir(exist_ok=True)
    if not key.exists() and not password.exists():
        password.write_text(secrets.token_hex(24), encoding='ascii')
    env = {**os.environ, 'SEATNOTE_TEST_PASS': password.read_text(encoding='ascii').strip()}
    if not key.exists():
        run(JDK / ('bin/keytool' + EXT), '-genkeypair', '-alias', 'localtest', '-keystore', key,
            '-storepass:env', 'SEATNOTE_TEST_PASS', '-keyalg', 'RSA', '-keysize', '3072',
            '-validity', '10000', '-dname', 'CN=SeatNote Personal Test', '-storetype', 'PKCS12',
            env=env)
    signer = [JAVA, '-jar', BT / 'lib/apksigner.jar']
    run(*signer, 'sign', '--ks', key, '--ks-pass', 'env:SEATNOTE_TEST_PASS',
        '--v4-signing-enabled', 'false', '--out', OUT / 'signed.apk', OUT / 'aligned.apk', env=env)
    run(*signer, 'verify', '--verbose', OUT / 'signed.apk')
    run(BT / ('zipalign' + EXT), '-c', '4', OUT / 'signed.apk')
    APK.parent.mkdir(exist_ok=True)
    shutil.copyfile(OUT / 'signed.apk', APK)
    print(APK, APK.stat().st_size, 'bytes')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--test-only', action='store_true')
    parser.add_argument('--assemble-only', action='store_true')
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    if not args.assemble_only:
        test()
    if not args.test_only:
        build()
