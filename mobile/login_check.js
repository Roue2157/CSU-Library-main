// No seat number or booking function is available to the login probe.
function checkLoginPage() {
    if (location.origin === "https://ca.csu.edu.cn") return "LOGIN";
    if (location.origin !== "https://libzw.csu.edu.cn" ||
        !location.pathname.startsWith("/h5/") || !document.body) return "WAIT";
    const route = location.hash.split("?")[0];
    const text = document.body.innerText || "";
    if (route === "#/login" || document.querySelector("input[type=password]") ||
        /请先登录|登录已过期|登录失效|请重新登录|立即登录|未登录/.test(text)) return "LOGIN";
    if (/请完成验证|请完成人机验证|拖动滑块|请输入验证码/.test(text)) return "VERIFY";
    if (route === "#/mo/home" && /座位预约/.test(text) && /我的中心/.test(text)) {
        location.hash = "#/mo/seat";
        return "WAIT";
    }
    // Wait for library data rather than assuming that a cached home page proves access.
    if (route === "#/mo/seat" && /潇湘校区馆/.test(text) &&
        /总数\s*[:：]?\s*\d+/.test(text) && /空闲\s*[:：]?\s*\d+/.test(text)) return "ACTIVE";
    return "WAIT";
}
