"""Prüft auf einem Emulator, dass Version 1 die Version 2 findet und einspielt. Aufruf: test.py <Android-Stufe>"""
import functools, hashlib, http.server, json, pathlib, re, subprocess, sys, threading, time
api, hier, P = int(sys.argv[1]), pathlib.Path(__file__).parent, 'app.zappwerk.remote'
apk = hier / 'apk'
b = (apk / '2.apk').read_bytes()
def bereit(sha): (apk / 'version.json').write_text(json.dumps(dict(version='2.0.0', build=2, apk='2.apk', sha256=sha, neu=[])))
def sh(*a): return subprocess.run(['adb', 'shell', *a], capture_output=True, text=True).stdout
def version(): return int(re.search(r'versionCode=(\d+)', sh('dumpsys', 'package', P))[1])
def warte(was, wahr, sek=90):
    ende = time.time() + sek
    while time.time() < ende:
        if wahr(): print('OK  ', was, flush=True); return
        time.sleep(2)
    print(sh('uiautomator', 'dump', '/sdcard/u.xml'), sh('cat', '/sdcard/u.xml')[:6000])
    print(subprocess.run(['adb', 'logcat', '-d', '-t', '300'], capture_output=True, text=True).stdout[-9000:])
    sys.exit('FEHLER ' + was)
def tippe(*texte):
    sh('uiautomator', 'dump', '/sdcard/u.xml'); x = sh('cat', '/sdcard/u.xml')
    for t in texte:
        m = re.search(r'text="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(t), x, re.I)
        if m:
            l, o, r, u = map(int, m.groups()); sh('input', 'tap', str((l + r) // 2), str((o + u) // 2)); return True
    return False
def start(): sh('am', 'start', '-n', P + '/.MainActivity')
def job(): sh('cmd', 'jobscheduler', 'run', '-f', P, '7')
anfragen = []
class H(http.server.SimpleHTTPRequestHandler):
    def do_GET(self): anfragen.append(self.path); super().do_GET()
threading.Thread(target=http.server.ThreadingHTTPServer(('', 8000), functools.partial(H, directory=apk)).serve_forever, daemon=True).start()

bereit(hashlib.sha256(b).hexdigest())
subprocess.run(['adb', 'install', '-r', str(apk / '1.apk')], check=True)
sh('appops', 'set', P, 'REQUEST_INSTALL_PACKAGES', 'allow')
start(); warte('App sucht beim Start', lambda: '/version.json' in anfragen)
warte('Prüfung ist geplant', lambda: 'app.zappwerk.remote/.UpdateJob' in sh('dumpsys', 'jobscheduler'))
if api >= 31:
    # Beschädigte Datei: nie installieren
    bereit('0' * 64); sh('input', 'keyevent', 'HOME'); time.sleep(3); job()
    warte('Datei wird geladen', lambda: '/2.apk' in anfragen); time.sleep(8)
    assert version() == 1, 'Beschädigtes Update wurde installiert'
    print('OK   beschädigte Datei abgelehnt')
    # Während der Benutzung: nur melden
    bereit(hashlib.sha256(b).hexdigest()); start(); time.sleep(4); n = anfragen.count('/2.apk'); job(); time.sleep(8)
    assert version() == 1 and anfragen.count('/2.apk') == n, 'Update während der Benutzung'
    print('OK   kein Update während der Benutzung')
    sh('input', 'keyevent', 'HOME'); time.sleep(3); job()
    warte('Update ohne Rückfrage', lambda: version() == 2)
else:
    warte('Knopf zum Einspielen', lambda: tippe('Install', 'Einspielen'))
    time.sleep(4)
    warte('Update nach Bestätigung', lambda: version() == 2 or (tippe('Install', 'Update', 'OK') and False))
start(); time.sleep(4)
warte('Neue Version läuft', lambda: P in sh('pidof', P) or sh('pidof', P).strip() != '')
print('ALLES OK auf Android-Stufe', api)
