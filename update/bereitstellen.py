#!/usr/bin/env python3
"""Legt die gebaute, signierte App als neues Update bereit: python3 update/bereitstellen.py "Was ist neu" ["Noch etwas" …]"""
import hashlib, json, pathlib, re, sys
hier = pathlib.Path(__file__).resolve().parent
gradle = (hier / '../app/build.gradle.kts').read_text()
version = re.search(r'versionName = "([\d.]+)"', gradle)[1]
build = int(re.search(r'\?\.toInt\(\) \?: (\d+)', gradle)[1])
alt = json.loads((hier / 'version.json').read_text()) if (hier / 'version.json').exists() else {'build': 0}
if len(sys.argv) < 2: sys.exit('Bitte angeben, was neu ist.')
if build <= alt['build']: sys.exit(f'versionCode {build} muss größer sein als {alt["build"]}.')
b = (hier / '../app/build/outputs/apk/release/app-release.apk').read_bytes()
(hier / 'Zappwerk.apk').write_bytes(b)
(hier / 'version.json').write_text(json.dumps({
    'version': version, 'build': build, 'apk': f'Zappwerk.apk?v={version}', 'size': len(b),
    'sha256': hashlib.sha256(b).hexdigest(), 'neu': sys.argv[1:]}, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print('Bereit:', version)
