const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");

const context = {};
vm.runInNewContext(fs.readFileSync("reservation_check.js", "utf8"), context);
const day = "2026-12-27";
const target = {type:1, status:1, beginTime:day + " 07:30:00"};
const showTime = day + " 07:30~22:00";
const check = (...data) => context.reservationResult(day, {code:0, data});

test("only an explicit success with a complete array can clear the booking", () => {
    for (const code of [0, "0"]) {
        assert.equal(context.reservationResult(day, {code, data:[]}), "EMPTY");
    }
    for (const response of [
        null, undefined, [], {}, "login", {success:true, data:[]}, {code:401, data:[]},
        {code:false, data:[]}, {code:null, data:[]}, {code:"", data:[]}, {code:"00", data:[]},
        {code:0}, {code:0, data:null}, {code:0, data:"[]"}, {code:0, data:{list:[]}},
        {code:0, data:[null]}, {code:0, data:[{}]}, {code:0, data:[{...target, status:6}, null]}
    ]) {
        assert.equal(context.reservationResult(day, response), "UNKNOWN", JSON.stringify(response));
    }
});

test("all seat types protect the target day, including string-valued types", () => {
    for (const type of [1, 3, 4, "1", "3", "4"]) {
        assert.equal(check({...target, type}), "ACTIVE");
        assert.equal(check({type, status:1, showTime}), "ACTIVE");
        assert.equal(check({...target, type, showTime}), "ACTIVE");
    }
});

test("seconds and milliseconds use the Beijing calendar across New Year", () => {
    const midnight = Date.parse("2026-12-31T16:00:00Z");
    for (const unit of [1, 1000]) {
        const result = ms => context.reservationResult("2027-01-01",
            {code:"0", data:[{...target, beginTime:ms / unit}]});
        assert.equal(result(midnight - 1000), "EMPTY");
        assert.equal(result(midnight), "ACTIVE");
    }
});

test("only ordinary seat status 6 indicates cancellation", () => {
    for (const status of [6, "6"]) {
        assert.equal(check({...target, status}), "EMPTY");
        assert.equal(check({...target, type:"1", status}, target), "ACTIVE");
        for (const type of [3, 4, "3", "4"]) {
            assert.equal(check({...target, type, status}), "ACTIVE");
        }
    }
});

test("today's seat and recognized non-seat entries do not prevent rebooking", () => {
    const today = {...target, beginTime:"2026-12-26 07:30:00"};
    const other = [2, 13, 14, 15, 16].map(type => ({...target, type}));
    assert.equal(check(today, ...other), "EMPTY");
    assert.equal(check(today, ...other, target), "ACTIVE");
});

test("unidentified or inconsistent records never grant permission to rebook", () => {
    for (const entry of [
        {...target, type:99}, {status:1, showTime}, {type:1, status:1},
        {type:3, status:1, beginTime:"invalid"}, {type:4, status:1, showTime:"07:30~22:00"},
        {...target, showTime:"2026-12-26 07:30~22:00"}
    ]) {
        assert.equal(check(entry), "UNKNOWN", JSON.stringify(entry));
        assert.equal(check(entry, target), "ACTIVE");
        assert.equal(check(target, entry), "ACTIVE");
    }
});

test("incomplete pages, overnight seats, bad dates and timezones", () => {
    for (const info of [{total:2}, {current_page:2}, {last_page:2}, {hasMore:true},
                         {has_more:true}, {next_page_url:"another"}]) {
        assert.equal(context.reservationResult(day, {code:0, data:[], ...info}), "UNKNOWN");
    }
    const earlier = {type:3, beginTime:"2026-12-25 18:00:00"};
    assert.equal(check(earlier), "UNKNOWN");
    assert.equal(check({...earlier, endTime:"2026-12-27 18:00:00"}), "ACTIVE");
    assert.equal(check({...earlier, endTime:"2026-12-24 18:00:00"}), "UNKNOWN");
    assert.equal(check({...target, beginTime:"2026-12-26T17:00:00Z"}), "ACTIVE");
    assert.equal(check({...target, beginTime:"2026-12-32 07:00:00"}), "UNKNOWN");
    assert.equal(context.reservationResult("2026-02-29",{code:0,data:[]}), "UNKNOWN");
});

test("foreign origins, login and verification cannot produce a clear result", () => {
    const page = {
        location:{origin:"https://libzw.csu.edu.cn", pathname:"/h5/", hash:"#/mo/home"},
        document:{body:{innerText:"我的中心 座位预约"}, querySelector:()=>null,
                  querySelectorAll:()=>[{src:"https://example.com/h5/assets/index.123.js"}]},
        window:{}
    };
    vm.runInNewContext(fs.readFileSync("reservation_check.js", "utf8"), page);
    assert.equal(page.checkReservationPage(day), "UNKNOWN");
    page.document.body.innerText = "请完成人机验证";
    assert.equal(page.checkReservationPage(day), "VERIFY");
    page.document.body.innerText = "请重新登录";
    assert.equal(page.checkReservationPage(day), "LOGIN");
    page.location.origin = "https://libzw.csu.edu.cn.example.com";
    assert.equal(page.checkReservationPage(day), "UNKNOWN");
    page.location.origin = "https://ca.csu.edu.cn";
    assert.equal(page.checkReservationPage(day), "LOGIN");
});
