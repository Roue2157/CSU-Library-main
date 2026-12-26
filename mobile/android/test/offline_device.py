"""Create a separate, network-disabled APK for emulator tests only. Never edit the distribution package."""
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
LAB = ROOT / '.android-local' / 'fixture'
SOURCE = ROOT / 'android' / 'app' / 'src' / 'main'
OUT = LAB / 'android' / 'app' / 'src' / 'main'
OUT.mkdir(parents=True, exist_ok=True)


def copy(path, dest, edits=()):
    dest.parent.mkdir(parents=True, exist_ok=True)
    if not edits:
        dest.write_bytes(path.read_bytes())
        return
    body = path.read_text(encoding='utf-8')
    for old, new in edits:
        assert old in body, old
        body = body.replace(old, new)
    dest.write_text(body, encoding='utf-8')


for asset in ('seat_view.js', 'seat_booking.js', 'login_check.js', 'reservation_check.js'):
    copy(ROOT / asset, LAB / asset)
copy(ROOT / 'android/build_apk.py', LAB / 'android/build_apk.py', [
    ("'cn.seatnote.local'", "'cn.seatnote.lab'"),
    ('cn/seatnote/local/R.java', 'cn/seatnote/lab/R.java'),
    ('dist/SeatNote-0.8.0.apk', 'dist/offline-lab.apk'),
    ('    libraries = webkit()', """    shutil.copyfile(ROOT.parent / 'site.html', OUT / 'assets/site.html')
    shutil.copyfile(ROOT.parent / 'current-fixture.js', OUT / 'assets/current-fixture.js')
    libraries = webkit()"""),
])
copy(ROOT / 'android/test/site.html', LAB / 'site.html')
copy(ROOT / 'android/test/current-fixture.js', LAB / 'current-fixture.js')
for path in SOURCE.rglob('*'):
    if not path.is_file():
        continue
    edits = []
    if path.suffix == '.kt':
        edits.append(('package cn.seatnote.local', 'package cn.seatnote.lab'))
    if path.name == 'AndroidManifest.xml':
        edits.extend([
            ('<uses-permission android:name="android.permission.INTERNET" />', ''),
            ('android:label="自习助手"', 'android:label="仅离线测试"'),
        ])
    if path.name in ('BookingService.kt', 'LoginService.kt', 'ReservationProbe.kt'):
        kind = 'current' if path.name == 'ReservationProbe.kt' else 'seat'
        edits.append(('view.loadUrl(Plan.HOME)', '''val fixtureHtml = view.context.assets.open("site.html").bufferedReader().use { it.readText() }
            val fixtureScenario = view.context.getSharedPreferences("fixture", android.content.Context.MODE_PRIVATE)
                .getString("scenario", "").orEmpty()
            view.loadDataWithBaseURL(Plan.HOME + "index.html",
                fixtureHtml.replace("TARGET_DATE", Plan.tomorrow().toString())
                    .replace("TEST_SCENARIO", fixtureScenario).replace("TEST_KIND", "KIND_HERE"),
                "text/html", "utf-8", Plan.HOME + "index.html")'''.replace("KIND_HERE", kind)))
    if path.name == 'ReservationProbe.kt':
        edits.append(('override fun shouldOverrideUrlLoading', '''override fun shouldInterceptRequest(
                    v: android.webkit.WebView, req: android.webkit.WebResourceRequest
                ): android.webkit.WebResourceResponse? {
                    if (req.url.toString() != Plan.HOME + "assets/index.offlinelab.js") return null
                    return android.webkit.WebResourceResponse("text/javascript", "UTF-8",
                        v.context.assets.open("current-fixture.js"))
                }
                override fun shouldOverrideUrlLoading'''))
    if path.name == 'LoginService.kt':
        edits.append(('monitor.record(status, reason=reason, warn=true)',
                      'monitor.record(status, reason=reason, warn=true).also { android.util.Log.i("SeatLab", "login $status manual=$manual") }'))
    if path.name == 'BookingService.kt':
        edits.extend([
            ('view.evaluateJavascript(js) { value ->', '''view.evaluateJavascript(js) { value ->
            val scenario = getSharedPreferences("fixture", MODE_PRIVATE).getString("scenario", "")
            if (current.seat == "XF5B002" && ((cmd == Command.SELECT && scenario == "lost") ||
                    (cmd == Command.SEND && scenario == "uncertain"))) {
                android.util.Log.i("SeatLab", "dropping callback $cmd")
                return@evaluateJavascript
            }'''),
            ('current.accept(code, slot, count, where)', '''android.util.Log.i("SeatLab", "${current.seat} ${current.command} -> $code $where")
        current.accept(code, slot, count, where)'''),
            ('current.timeout(clicking, why)', '''android.util.Log.i("SeatLab", "${current.seat} $why risky=$clicking")
        current.timeout(clicking, why)'''),
            ('alerts.report(result, trial, id)', '''alerts.report(result, trial, id)
            android.util.Log.i("SeatLab", "END ${result.title} ${result.detail}")'''),
        ])
    if path.name == 'MainActivity.kt':
        edits.append(('"最近一次预约记录"', '"预约记录 · 离线模拟"'))
        edits.append(('"立即预约明天的座位？"', '"立即预约 · 离线模拟"'))
        edits.append(('        content(scroll)', '''        content(scroll)
        if (state == null && intent.getBooleanExtra("probe", false)) {
            prefs.seats = listOf("XF5B002")
            monitor.configure(true)
            monitor.record(LoginStatus.ACTIVE,manualLogin = true)
            monitor.setLoginDate(System.currentTimeMillis() - 6*LoginHistory.DAY + 25_000L)
            monitor.checkNow(true)
            alerts.setTest(true,true)
        }
        val manualCase = intent.getStringExtra("manualCase")
        val scenario = intent.getStringExtra("scenario")?.takeIf {
            it in setOf("lost","stuck","rejected","uncertain","receipt","normal","loop",
                "canceled","active","empty","offline","expired","conflict")
        }.orEmpty()
        if (state == null && manualCase in setOf("solo","retry","upcoming","reserved","uncertain")) {
            val day = Plan.tomorrow().toString()
            val test = getSharedPreferences("study", MODE_PRIVATE).edit()
                .remove("lastDay").remove("realDay").remove("realStatus").remove("realRun")
                .remove("reservationCheckedAt").remove("reservationCheckedStatus").remove("reservationCheckedDay")
                .remove("result").remove("detail").remove("bookingTrace").remove("resultAt")
                .remove("resultTrial")
            if (manualCase in setOf("retry","reserved","uncertain")) {
                val title = when (manualCase) {
                    "reserved" -> "预约成功"
                    "uncertain" -> "预约结果待核实"
                    else -> "预约失败"
                }
                test.putString("lastDay", day).putString("result", title)
                    .putString("detail", "$day · XF5B002" + if (manualCase == "retry") "  执行超时。" else "")
                    .putLong("resultAt", System.currentTimeMillis())
            }
            test.apply()
            getSharedPreferences("fixture", MODE_PRIVATE).edit().putString("scenario",scenario).apply()
            prefs.seats = listOf("XF5B002","XF5B004")
            prefs.auto = manualCase != "solo"
            prefs.enabled = prefs.auto
            val next = ZonedDateTime.now(Plan.zone).plusMinutes(12)
            prefs.minute = if (manualCase == "upcoming") next.hour*60+next.minute else Plan.DEFAULT_MINUTE
            alerts.daily()
        }
        if (state == null && intent.getBooleanExtra("simulate", false)) {
            getSharedPreferences("study",MODE_PRIVATE).edit().remove("lastDay")
                .remove("reservationCheckedAt").remove("reservationCheckedStatus").remove("reservationCheckedDay").apply()
            getSharedPreferences("fixture", MODE_PRIVATE).edit().putString("scenario",scenario).apply()
            prefs.seats = if (scenario.isEmpty()) listOf("XF5B001", "XF5B003", "XF5B002")
                else listOf("XF5B002", "XF5B004")
            val offset = if (intent.getBooleanExtra("precheck", false)) 374L else 74L
            val upcoming = ZonedDateTime.now(Plan.zone).plusSeconds(offset)
            prefs.minute = upcoming.hour*60 + upcoming.minute
            prefs.auto = true
            prefs.enabled = true
            alerts.daily()
            if (intent.getBooleanExtra("fast", false)) {
                handler.postDelayed({
                    val now = System.currentTimeMillis()
                    val stamp = Instant.ofEpochMilli(now).atZone(Plan.zone)
                    prefs.minute = stamp.hour * 60 + stamp.minute
                    prefs.armed = now
                    alerts.fire(false, now)
                }, 3000L)
            }
        }'''))
    copy(path, OUT / path.relative_to(SOURCE), edits)

subprocess.run([sys.executable, str(LAB / 'android/build_apk.py'), '--assemble-only'], check=True)
