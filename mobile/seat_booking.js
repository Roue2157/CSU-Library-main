// Only the dedicated background WebView loads this script. No bridge, network API,
// cookies, form values, or full page content leave the document.
function bookingStep(day, seat, cmd, slot, rehearsal) {
    const signal = code => ({code});
    const wait = where => ({code:"WAIT", where});
    if (location.href === "about:blank" || location.origin === "null") return wait("BROWSER");
    if (location.origin === "https://ca.csu.edu.cn") return signal("LOGIN");
    if (location.origin !== "https://libzw.csu.edu.cn" || !location.pathname.startsWith("/h5/") ||
        !/^\d{4}-\d{2}-\d{2}$/.test(day) || !/^XF[1-7][A-Z]\d{3}$/.test(seat) ||
        (rehearsal && cmd !== "SCAN")) return signal("BLOCKED");
    if (!document.body) return wait("BROWSER");
    const visible = (selector, root = document) => Array.from(root.querySelectorAll(selector))
        .filter(el => el.getClientRects().length && getComputedStyle(el).visibility !== "hidden");
    const label = el => (el.innerText || "").trim();
    const compact = el => label(el).replace(/\s+/g, "");
    const enabled = el => !el.disabled && el.getAttribute("aria-disabled") !== "true" &&
        getComputedStyle(el).pointerEvents !== "none";
    const click = (el, code) => {
        if (!enabled(el)) return wait("BUTTON");
        el.click();
        return signal(code);
    };
    const route = location.hash.split("?")[0];
    const params = new URLSearchParams(location.hash.split("?")[1] || "");
    const zone = seat.slice(2, 4);
    const floor = "一二三四五六七"[Number(zone[0]) - 1];
    const area = zone[1] + "区";
    const region = "潇湘校区馆-" + floor + "楼-" + area;
    const exactSummary = (rows, timeRow, placeRow, seatRow) => {
        if (rows.length < 3 || !slot) return false;
        const values = rows.map(row => Array.from(row.querySelectorAll("span")).map(compact));
        const value = i => values[i].length === 2 ? values[i][1] : "";
        const time = value(timeRow).replace(/[~～至]/g, "-");
        const place = value(placeRow);
        return seatNumber(value(seatRow)) === seat && time === day + slot.replace(/\s/g, "") &&
            (place === region || place.startsWith(region + "(") || place.startsWith(region + "（"));
    };
    const screen = readSeatView(day, seat);
    if (screen.page === "login") return signal("LOGIN");
    // The site's result dialog presents time, place and seat, in that order.
    const results = visible(".showInfoCon");
    if (results.length) {
        if (results.length !== 1 || !["RULE", "RESULT"].includes(cmd)) return signal("BLOCKED");
        const box = results[0];
        const titles = visible(".infoText", box);
        const rows = visible(".toastItem", box);
        if (titles.length !== 1 || !exactSummary(rows, 0, 1, 2)) return signal("MISMATCH");
        const title = compact(titles[0]).replace(/[！!~～。]+$/, "");
        if (/^(座位)?预约成功$/.test(title)) return signal("SUCCESS");
        if (!/^(座位)?预约失败$/.test(title)) return signal("BLOCKED");
        const reason = rows.slice(3).map(compact).join("");
        if (/已有预约|您已预约|你已预约|已存在.*预约|重复预约|已有.*记录|已预约过|不能同时预约/.test(reason))
            return signal("EXISTING");
        if (/黑名单|违约|权限|资格|未开放|次数|上限|禁止|不允许预约/.test(reason)) return signal("DENIED");
        if (/(座位|位置|座号|资源|时段|时间段).{0,14}(被预约|已占用|被占用|已约满|不可预约|不可用|已被预订|已被选|已被使用|已满)|该座位已预约|已被他人预约|已被抢/.test(reason))
            return signal("REJECTED");
        return signal("FAILED");
    }
    if (visible(".van-dialog, .ant-modal, [role=alertdialog], iframe[src*='captcha'], .geetest_panel").length ||
        /请完成验证|请完成人机验证|请拖动滑块|请输入验证码/.test(document.body.innerText)) return signal("VERIFY");
    if (cmd === "RESULT") return wait("RECEIPT");

    const rules = visible(".ruleCon");
    if (rules.length) {
        if (rules.length !== 1 || !["RULE","SEND"].includes(cmd)) return signal("BLOCKED");
        const panel = rules[0];
        if (route !== "#/mo/seat/appointment" || params.get("date") !== day ||
            !exactSummary(visible(".area_item", panel), 2, 0, 1)) return signal("MISMATCH");
        const buttons = visible(".bottomAction button", panel)
            .filter(el => /^(我已知晓|已知晓|我知道了|知道了|已了解|我已了解|知晓|已阅读|我已阅读|我已知悉|已知悉|知悉|我已阅读并知晓)$/.test(compact(el)));
        // Only use the normal, enabled acknowledgement control. Never change its state.
        if (buttons.length !== 1 || !enabled(buttons[0])) {
            if (cmd === "RULE") {
                const text = visible(".propsCon", panel);
                if (text.length === 1) text[0].scrollIntoView({block:"end"});
            }
            return signal("RULE_WAIT");
        }
        if (cmd === "RULE") return signal("RULE_READY");
        return click(buttons[0], "SENT");
    }
    if (cmd === "RULE" || cmd === "SEND") return wait("RULES");
    if (visible(".van-loading, .van-overlay, .ant-spin-spinning").length) return wait("OVERLAY");
    if (cmd === "SCAN" && (screen.page === "home" || screen.page === "campus" ||
        (screen.page === "seats" && screen.code !== zone))) {
        location.hash = "#/mo/seat/space?id=1&date=" + day;
        return signal("NAVIGATED");
    }
    if (screen.page === "areas" && cmd === "SCAN") {
        if (params.get("id") !== "1" || params.get("date") !== day) return signal("MISMATCH");
        if (!screen.day) return wait("SLOT");
        if (!Object.keys(screen.areas).length) return wait("ZONE");
        const cards = visible(".libraryItem").filter(card => readRoom(card)?.code === zone);
        if (!cards.length) return {code:"AREA_MISSING", count:Object.keys(screen.areas).length};
        if (cards.length !== 1 || !(zone in screen.areas)) return signal("BLOCKED");
        const book = visible("button", cards[0]).filter(el => compact(el) === "预约");
        if (book.length !== 1) return wait("CARD");
        if (book[0].disabled) return signal("TAKEN");
        return click(book[0], "ENTERED");
    }
    if (screen.page !== "seats") return wait("BROWSER");
    if (params.get("date") !== day || screen.code !== zone) return signal("MISMATCH");
    if (!screen.day || !screen.slot) return wait("SLOT");
    if (cmd !== "SCAN" && slot !== screen.slot) return signal("MISMATCH");
    const seats = visible(".seatItem");
    if (cmd === "SCAN") {
        const mode = visible(".item.activeBtn").filter(el => compact(el) === "列表模式");
        if (mode.length === 1 && !mode[0].classList.contains("itemActive")) return click(mode[0], "LIST");
        if (!seats.length) return wait("ROWS");
    }
    const items = seats.filter(el => itemNumber(el) === seat);
    if (!items.length) {
        if (cmd !== "SCAN" || !screen.count) return wait("ITEM");
        return {code:"ABSENT",count:screen.count};
    }
    if (items.length !== 1) return signal("BLOCKED");
    const item = items[0];
    if (item.classList.contains("notSelected") || item.disabled || item.getAttribute("aria-disabled") === "true")
        return signal(cmd === "SCAN" ? "TAKEN" : "LOST");
    if (!screen.found || !item.classList.contains("activeBtn")) return wait("ITEM");
    const reserve = visible("button.reserve-btn");
    if (reserve.length !== 1) return wait("BUTTON");
    if (compact(reserve[0]) !== "立即预约") return signal("CLOSED");
    // CHECK cannot click. OPEN repeats every check in the same call as the click.
    if (cmd === "CHECK" || cmd === "OPEN") {
        const selected = chosenNumber(document.body.innerText);
        if (selected && selected !== "-" && selected !== seat) return signal("MISMATCH");
        if (selected !== seat || !item.classList.contains("active")) return wait("PICK");
        if (screen.selection !== "pending" || !enabled(reserve[0])) return wait("BUTTON");
        if (cmd === "CHECK") return signal("PICK_READY");
        return click(reserve[0], "OPENED");
    }
    if (screen.selection !== "empty") return signal("BLOCKED");
    if (cmd === "SCAN") return {code:"FREE", slot:screen.slot};
    return cmd === "SELECT" ? click(item, "SELECTED") : signal("BLOCKED");
}
