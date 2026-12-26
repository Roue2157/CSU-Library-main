// Read labels from the dedicated controls. Line wrapping and optional category badges
// on the mobile site must not change which room or seat is matched.
function seatText(text) {
    return String(text || "").normalize("NFKC").toUpperCase().replace(/[\s\u200B\uFEFF]+/g, "");
}
function seatNumber(text) {
    const code = seatText(text);
    return /^XF[1-7][A-Z]\d{3}$/.test(code) ? code : "";
}
function itemNumber(el) {
    const numbers = new Set(Array.from(el.querySelectorAll?.("span") || [])
        .map(e => seatNumber(e.innerText)).filter(Boolean));
    if (numbers.size) return numbers.size === 1 ? numbers.values().next().value : "";
    return seatNumber(el.innerText);
}
function chosenNumber(text) {
    const row = text.match(/(?:^|\n)\s*已选座位\s*[：:]\s*([^\n]+)(?:\n|$)/);
    if (!row) return "";
    return row[1].trim() === "-" ? "-" : seatNumber(row[1]);
}
function readRoom(card) {
    const text = seatText(card.innerText);
    const badge = card.querySelector?.(".leftBadge");
    const title = Array.from(card.querySelectorAll?.(".bottomItem .title span") || []);
    let area, floor;
    if (badge && title.length >= 2) {
        if (seatText(badge.innerText) !== "潇湘校区馆") return null;
        area = seatText(title[0].innerText).match(/^([A-Z])区/);
        floor = seatText(title[1].innerText).match(/^([一二三四五六七1-7])[楼层]$/);
    } else {
        const parts = text.match(/^潇湘校区馆(?:-[^-]{1,24}-)?([A-Z])区(?:\([^)]*\))?([一二三四五六七1-7])[楼层]总数/);
        if (parts) { area = parts; floor = ["",parts[2]]; }
    }
    if (!area || !floor) return null;
    const level = Number(floor[1]) || "一二三四五六七".indexOf(floor[1]) + 1;
    const total = text.match(/总数[:]?(\d+)/);
    return {code:String(level) + area[1], count:total ? Number(total[1]) : 0};
}

// Read only the controls displayed by the official H5 reservation pages.
// Never return page text, form values, full URLs or account identifiers.
function readSeatView(targetDay, wanted) {
    if (location.origin === "https://ca.csu.edu.cn") return {page: "cas"};
    if (location.origin !== "https://libzw.csu.edu.cn" ||
        !location.pathname.startsWith("/h5/")) return {page: "other"};
    const route = location.hash.split("?")[0];
    if (route === "#/login" || document.querySelector("input[type=password]"))
        return {page: "login"};
    if (!["#/mo/home", "#/mo/seat", "#/mo/seat/space", "#/mo/seat/appointment"].includes(route))
        return {page: "other"};
    const text = document.body?.innerText || "";
    if (/请先登录|登录已过期|登录失效|请重新登录|立即登录|未登录/.test(text))
        return {page: "login"};
    if (route === "#/mo/home")
        return {page: /座位预约/.test(text) && /我的中心/.test(text) ? "home" : "other"};

    const visible = selector => Array.from(document.querySelectorAll(selector))
        .filter(node => node.getClientRects().length > 0);
    const zoneCode = (floor, area) => String("一二三四五六七".indexOf(floor) + 1) + area;
    if (route === "#/mo/seat" || route === "#/mo/seat/space") {
        const day = text.trimStart().split("\n")[0].trim().replace(/\s+/g, " ") === targetDay + " 明天";
        if (route === "#/mo/seat") return {page: "campus", day};
        const areas = {};
        for (const card of visible(".libraryItem")) {
            const room = readRoom(card);
            if (room) areas[room.code] = room.count;
        }
        return {page: "areas", day, areas};
    }

    const zone = text.match(/(?:^|\n)潇湘校区馆\s*-\s*([一二三四五六七])楼\s*-\s*([A-Z])区/);
    if (!zone) return {page: "otherCampus"};
    const code = zoneCode(zone[1], zone[2]);
    // Both dates are rendered together. Only a checked radio indicates the chosen day.
    const checked = Array.from(document.querySelectorAll('input[type="radio"]:checked'))
        .map(el => el.closest("label"))
        .filter(label => label?.getClientRects().length)
        .map(label => label.innerText.trim().replace(/\s+/g, " "));
    const days = checked.filter(s => /^\d{2}-\d{2} (今天|明天)$/.test(s));
    const slots = checked.filter(s => /^\d{2}:\d{2} - \d{2}:\d{2}$/.test(s));
    const seats = new Set(visible(".seatItem").map(itemNumber)
        .filter(s => /^XF[1-7][A-Z]\d{3}$/.test(s) && s.slice(2, 4) === code));
    const submit = visible("button").filter(b => b.innerText.trim() === "立即预约");
    const selected = chosenNumber(text);
    let selection = "unknown";
    if (selected && submit.length === 1) {
        if (selected === "-" && submit[0].disabled === true) selection = "empty";
        if (selected !== "-" && submit[0].disabled === false) selection = "pending";
    }
    return {
        page: "seats", code,
        day: days.length === 1 && days[0] === targetDay.slice(5) + " 明天",
        slot: slots.length === 1 ? slots[0] : null,
        count: seats.size,
        found: !!wanted && seats.has(wanted), selection,
        ...(Array.isArray(wanted) ? {matches: wanted.filter(id => seats.has(id))} : {})
    };
}
