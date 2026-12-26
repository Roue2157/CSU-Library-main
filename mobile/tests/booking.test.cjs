const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const src = fs.readFileSync("seat_view.js","utf8")+"\n"+fs.readFileSync("seat_booking.js","utf8");
const day = "2027-01-01", seat = "XF3A056", slot = "07:30 - 22:00";
const room = "潇湘校区馆-三楼-A区";
const time = day+" 07:30~22:00";
function node(innerText, classes = "", children = {}) {
    return {
        innerText, children, disabled:false, clicks:0,
        querySelectorAll(key) {return this.children[key] || [];},
        querySelector(key) {return this.querySelectorAll(key)[0];},
        getClientRects() {return this.hidden ? [] : [{}];},
        classList:{ contains(key) {return classes.split(" ").includes(key);} },
        getAttribute(){return null;},
        click(){this.clicks++;},
        scrollIntoView(){}
    };
}
function page() {
    const location = {origin:"https://libzw.csu.edu.cn", pathname:"/h5/index.html",
        hash:"#/mo/seat/appointment?id=48&date="+day};
    const button = node("立即预约");
    button.disabled = true;
    const list = node(seat,"seatItem activeBtn",{span:[node(seat)]});
    const labels = ["01-01 明天",slot];
    const doc = node("", "", {
        'input[type="radio"]:checked':labels.map((_,i)=>({closest:()=>node(labels[i])})),
        ".seatItem":[list], "button":[button],"button.reserve-btn":[button]
    });
    doc.body = node(room+"\n日期\n12-31 今天\n01-01 明天\n时间\n"+slot+"\n已选座位： -\n立即预约");
    const context = {location,document:doc,URLSearchParams,getComputedStyle:()=>({})};
    vm.runInNewContext(src,context);
    const step = (cmd, dry=false, id=seat) => context.bookingStep(day,id,cmd,slot,dry).code;
    const detail = (cmd,id=seat) => context.bookingStep(day,id,cmd,slot,false);
    return {location,doc,labels,button,list,step,detail,c:doc.children};
}
function row(value) {return node("label"+value, "", {span:[node("label"), node(value)]});}
function result(p,title,reason="",id=seat) {
    p.c[".showInfoCon"] = [node("","",{".infoText":[node(title)],
        ".toastItem":[time,room,id,reason].map(row)})];
}
test("login, loading, wrong origin, captcha and other dates stop before booking",()=>{
    const p=page();
    p.location.origin="null";
    assert.equal(p.step("SCAN"),"WAIT");
    p.location.origin="https://ca.csu.edu.cn";
    assert.equal(p.step("SCAN"),"LOGIN");
    p.location.origin="https://libzw.csu.edu.cn.evil.test";
    assert.equal(p.step("SCAN"),"BLOCKED");
    p.location.origin="https://libzw.csu.edu.cn";
    p.doc.body.innerText+="\n请输入验证码";
    assert.equal(p.step("SCAN"),"VERIFY");
    p.doc.body.innerText=room+"\n已选座位： -\n立即预约";
    p.labels[0]="12-31 今天";
    assert.equal(p.step("SELECT"),"WAIT");
    p.location.hash="#/mo/seat/appointment?id=48&date=2026-12-31";
    assert.equal(p.step("SELECT"),"MISMATCH");
    assert.equal(p.list.clicks,0);
});
test("home routes to the correct day then enters only the matching room",()=>{
    const p=page();
    p.location.hash="#/mo/home";
    p.doc.body.innerText="座位预约\n我的中心";
    assert.equal(p.step("SCAN",true),"NAVIGATED");
    assert.equal(p.location.hash,"#/mo/seat/space?id=1&date="+day);
    p.doc.body.innerText=day+" 明天\n筛选";
    const a=node("预约"), b=node("预约");
    p.c[".libraryItem"]=["A","B"].map((v,i)=>node("潇湘校区馆\n"+v+"区\n三楼\n总数\n164\n空闲\n162\n预约","",{button:[i?b:a]}));
    assert.equal(p.step("SCAN"),"ENTERED");
    assert.equal(a.clicks,1);
    assert.equal(b.clicks,0);
});
test("test mode cannot select, open rules, or send, even with injected commands",()=>{
    const p=page();
    assert.equal(p.step("SCAN",true),"FREE");
    for(const cmd of ["SELECT","CHECK","OPEN","SEND"]) assert.equal(p.step(cmd,true),"BLOCKED");
    assert.equal(p.list.clicks+p.button.clicks,0);
    p.c[".seatItem"]=[node(seat+"\n不可用","seatItem activeBtn notSelected",{span:[node(seat)]})];
    assert.equal(p.step("SCAN"),"TAKEN");
    assert.equal(p.step("SCAN",false,"XF3A057"),"ABSENT");
});

test("selected ID, checked time and exact matching enabled acknowledgement required",()=>{
    const p=page();
    assert.equal(p.step("SELECT"),"SELECTED");
    p.button.disabled=false;
    p.doc.body.innerText=room+"\n已选座位： XF3A057\n立即预约";
    p.c[".seatItem"]=[node(seat,"seatItem activeBtn active")];
    assert.equal(p.step("OPEN"),"MISMATCH");
    p.doc.body.innerText=room+"\n已选座位： "+seat+"\n立即预约";
    p.labels[1]="08:30 - 22:00";
    assert.equal(p.step("OPEN"),"MISMATCH");
    p.labels[1]=slot;
    assert.equal(p.step("OPEN"),"OPENED");
    assert.equal(p.button.clicks,1);
    const yes=node("已知晓");
    yes.disabled=true;
    const rules=node("", "", {".area_item":[room,seat,time].map(row),".bottomAction button":[yes]});
    p.c[".ruleCon"]=[rules];
    assert.equal(p.step("RULE"),"RULE_WAIT");
    assert.equal(p.step("SEND"),"RULE_WAIT");
    assert.equal(yes.clicks,0);
    yes.disabled=false;
    assert.equal(p.step("RULE"),"RULE_READY");
    rules.children[".area_item"][2]=row("2026-12-31 07:30~22:00");
    assert.equal(p.step("SEND"),"MISMATCH");
    rules.children[".area_item"][2]=row(time);
    assert.equal(p.step("SEND"),"SENT");
    assert.equal(p.step("RESULT"),"WAIT");
    assert.equal(yes.clicks,1);
});
test("a receipt must match the attempt and contain a definitive result",()=>{
    const p=page();
    p.doc.body.innerText+="\n预约成功后请记得签到";
    assert.equal(p.step("RESULT"),"WAIT");
    result(p,"预约成功！");
    assert.equal(p.step("SCAN"),"BLOCKED");
    assert.equal(p.step("RESULT"),"SUCCESS");
    result(p,"取消预约成功");
    assert.equal(p.step("RESULT"),"BLOCKED");
    result(p,"预约成功","","XF3A057");
    assert.equal(p.step("RESULT"),"MISMATCH");
    result(p,"预约失败","该座位已被预约");
    assert.equal(p.step("RESULT"),"REJECTED");
    result(p,"预约失败","您已有预约");
    assert.equal(p.step("RESULT"),"EXISTING");
    result(p,"预约失败","没有权限预约");
    assert.equal(p.step("RESULT"),"DENIED");
    result(p,"预约失败","未知原因");
    assert.equal(p.step("RESULT"),"FAILED");
});

test("XF5B002 room with category, inline title and a different campus's identical room",()=>{
    const p=page();
    p.location.hash="#/mo/seat/space?id=1&date="+day;
    p.doc.body.innerText=day+" 明天\n筛选";
    const right=node("预约"),wrong=node("预约");
    const roomCard=(campus,button)=>node(campus+"\n- 普通座位 -\nB区五楼\n总数122 空闲70\n预约","",{
        ".leftBadge":[node(campus)], ".bottomItem .title span":[node("B区"),node("五楼")], button:[button]
    });
    p.c[".libraryItem"]=[roomCard("天心校区馆",wrong),roomCard("潇湘校区馆",right)];
    assert.equal(p.step("SCAN",true,"XF5B002"),"ENTERED");
    assert.equal(right.clicks,1);
    assert.equal(wrong.clicks,0);
    assert.equal(p.step("SCAN",true,"XF5C002"),"AREA_MISSING");
});
test("5B002 is resolved by the label, including spaces, without accepting another seat",()=>{
    const p=page();
    p.doc.body.innerText="潇湘校区馆-五楼-B区\n已选座位： -\n立即预约";
    const target="XF5B002";
    for (const shown of [target,"XF5 B002","ＸＦ５Ｂ００２","XF5\u200BB002"]) {
        const e=node(shown,"seatItem activeBtn",{span:[node(shown)]});
        p.c[".seatItem"]=[e];
        assert.equal(p.step("SCAN",true,target),"FREE");
        assert.equal(e.clicks,0);
        assert.equal(p.step("SCAN",true,"XF5B190"),"ABSENT");
        assert.equal(p.step("SELECT",false,target),"SELECTED");
    }
    p.c[".seatItem"]=[node("XF5B002\n已约","seatItem activeBtn notSelected",{span:[node(target),node("已约")]})];
    assert.equal(p.step("SCAN",true,target),"TAKEN");
    p.c[".seatItem"]=[node("XF5B0020","seatItem activeBtn")];
    assert.equal(p.step("SCAN",true,target),"WAIT");
    p.c[".seatItem"]=[node(target,"seatItem activeBtn active")];
    p.doc.body.innerText="潇湘校区馆-五楼-B区\n已选座位： XF5 B002\n立即预约";
    p.button.disabled=false;
    assert.equal(p.step("OPEN",false,target),"OPENED");
});
test("5B002 waits for selection and button without clicking, then rechecks before OPEN",()=>{
    const p=page(), target="XF5B002", area="潇湘校区馆-五楼-B区";
    p.c[".seatItem"]=[node(target,"seatItem activeBtn"),node("XF5B004","seatItem activeBtn")];
    p.doc.body.innerText=area+"\n已选座位： -\n立即预约";
    assert.equal(p.step("SELECT",false,target),"SELECTED");
    assert.equal(p.detail("CHECK",target).where,"PICK");
    p.c[".seatItem"][0]=node(target,"seatItem activeBtn active");
    p.doc.body.innerText=area+"\n已选座位：\nXF5 B002\n立即预约";
    assert.equal(p.detail("CHECK",target).where,"BUTTON");
    p.button.disabled=false;
    assert.equal(p.step("CHECK",false,target),"PICK_READY");
    assert.equal(p.button.clicks,0);
    p.doc.body.innerText=area+"\n已选座位： XF5B004\n立即预约";
    assert.equal(p.step("OPEN",false,target),"MISMATCH");
    assert.equal(p.button.clicks,0);
    p.doc.body.innerText=area+"\n已选座位： XF5B002\n立即预约";
    assert.equal(p.step("OPEN",false,target),"OPENED");
    assert.equal(p.button.clicks,1);
    assert.equal(p.detail("RESULT",target).where,"RECEIPT");
    assert.equal(p.button.clicks,1);
});

test("the independent login probe requires campus data, does not submit or inspect inputs",()=>{
    const p=page(), env={document:p.doc,location:p.location};
    vm.runInNewContext(fs.readFileSync("login_check.js","utf8"),env);
    p.location.hash="#/mo/home";
    p.doc.body.innerText="座位预约\n我的中心";
    assert.equal(env.checkLoginPage(),"WAIT");
    assert.equal(p.location.hash,"#/mo/seat");
    assert.equal(env.checkLoginPage(),"WAIT");
    p.doc.body.innerText="潇湘校区馆\n空闲 0 / 总数 2707";
    assert.equal(env.checkLoginPage(),"ACTIVE");
    p.doc.body.innerText="请输入验证码";
    assert.equal(env.checkLoginPage(),"VERIFY");
    p.doc.body.innerText="请重新登录";
    assert.equal(env.checkLoginPage(),"LOGIN");
    p.location.origin="https://ca.csu.edu.cn";
    assert.equal(env.checkLoginPage(),"LOGIN");
    p.location.origin="https://not-csu.invalid";
    assert.equal(env.checkLoginPage(),"WAIT");
    assert.equal(p.button.clicks+p.list.clicks,0);
});
