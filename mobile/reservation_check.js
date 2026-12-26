// Read the same complete, current list as the school's 「当前预约」 screen.
// No history pagination, DOM clicks, account identifiers or credentials.
function reservationResult(day, response) {
    if (!response || ![0, "0"].includes(response.code) || !Array.isArray(response.data) ||
        !/^\d{4}-\d{2}-\d{2}$/.test(day)) return "UNKNOWN";
    const start = Date.parse(day + "T00:00:00+08:00");
    if (!Number.isFinite(start) || beijingDate(start) !== day) return "UNKNOWN";
    const today = beijingDate(start - 86400000);
    const rows = response.data;
    if (response.total != null && String(response.total) !== String(rows.length)) return "UNKNOWN";
    if (response.hasMore || response.has_more || response.next_page_url ||
        Number(response.current_page) > 1 || Number(response.last_page) > 1) return "UNKNOWN";

    function beijingDate(ms) {
        return new Date(ms + 8 * 3600000).toISOString().slice(0, 10);
    }
    function dateOf(value) {
        if (typeof value !== "string" && typeof value !== "number") return "";
        const raw = String(value).trim();
        if (/^\d{10}(?:\d{3})?$/.test(raw)) return beijingDate(Number(raw) * (raw.length === 10 ? 1000 : 1));
        const full = raw.match(/^(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?(?=$|[\sT(（])/);
        if (!full) return "";
        const iso = full[1] + "-" + full[2].padStart(2, "0") + "-" + full[3].padStart(2, "0");
        if (/T.*(?:Z|[+-]\d{2}:?\d{2})$/.test(raw)) {
            const instant = Date.parse(raw);
            return Number.isFinite(instant) ? beijingDate(instant) : "";
        }
        const midnight = Date.parse(iso + "T00:00:00+08:00");
        return Number.isFinite(midnight) && beijingDate(midnight) === iso ? iso : "";
    }

    let ambiguous = false;
    for (const record of rows) {
        if (!record || !["number", "string"].includes(typeof record.type)) {
            ambiguous = true;
            continue;
        }
        const type = String(record.type);
        if (["2", "13", "14", "15", "16"].includes(type)) continue; // rooms, events, lockers
        if (!["1", "3", "4"].includes(type)) {
            ambiguous = true;
            continue;
        }
        const begin = dateOf(record.beginTime);
        const display = dateOf(record.showTime);
        const date = begin || display;
        if (!date || (begin && display && begin !== display) ||
            (record.beginTime != null && record.beginTime !== "" && !begin)) {
            ambiguous = true;
            continue;
        }
        if (type === "1" && [6, "6"].includes(record.status)) continue;
        if (date === day) return "ACTIVE";
        // A multi-day booking can span tomorrow. Only a clearly separate day is safe.
        const end = dateOf(record.endTime);
        if (end && date < day && end >= day) return "ACTIVE";
        if ((end && end < date) || (record.endTime && !end) ||
            (date < day && !end && (type !== "1" || date < today))) ambiguous = true;
    }
    return ambiguous ? "UNKNOWN" : "EMPTY";
}

// Run in a new foreground WebView with the site's own session. Only a status
// leaves this page. The SPA may briefly visit CAS before returning to /mo/home.
function checkReservationPage(day) {
    if (location.origin === "https://ca.csu.edu.cn") return "LOGIN";
    if (location.origin !== "https://libzw.csu.edu.cn" || !location.pathname.startsWith("/h5/"))
        return "UNKNOWN";
    if (!document.body) return "WAIT";
    const text = document.body.innerText || "";
    const route = location.hash.split("?")[0];
    if (route === "#/login" || document.querySelector("input[type=password]") ||
        /请先登录|登录已过期|登录失效|请重新登录|立即登录|未登录/.test(text)) return "LOGIN";
    if (/请完成验证|请完成人机验证|拖动滑块|请输入验证码/.test(text)) return "VERIFY";
    if (route !== "#/mo/home" || !/座位预约/.test(text) || !/我的中心/.test(text)) return "WAIT";
    if (window.__seatNoteCurrent) return window.__seatNoteCurrent;

    const scripts = Array.from(document.querySelectorAll('script[type="module"][src]'))
        .map(node => node.src)
        .filter(src => /^https:\/\/libzw\.csu\.edu\.cn\/h5\/assets\/index\.[\w-]+\.js$/.test(src));
    if (scripts.length !== 1) return "UNKNOWN";
    window.__seatNoteCurrent = "WAIT";
    // Reuse the already-loaded H5 module. Match the exact read-only current-list
    // wrapper, never guess obfuscated export names or build a signed request.
    import(scripts[0]).then(async api => {
        const match = /^function\s+[\w$]+\(([\w$]+)\)\s*\{return\s+[\w$]+\(\{url:["']\/v4\/index\/subscribe["'],method:["']POST["'],isLoading:!1,data:\1\}\)\}$/;
        const current = Object.values(api).filter(fn => typeof fn === "function" &&
            match.test(Function.prototype.toString.call(fn)));
        if (current.length !== 1) return "UNKNOWN";
        const reply = await current[0]({});
        if (reply && [401, "401"].includes(reply.code)) return "LOGIN";
        return reservationResult(day, reply);
    }).then(code => { window.__seatNoteCurrent = code; })
      .catch(() => { window.__seatNoteCurrent = "UNKNOWN"; });
    return "WAIT";
}
