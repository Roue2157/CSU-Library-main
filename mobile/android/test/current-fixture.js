// Keep this wrapper's source shape identical to the read-only method recognized by the probe.
function fixture() { return Promise.resolve(window.currentFixture); }
export function current(data){return fixture({url:"/v4/index/subscribe",method:"POST",isLoading:!1,data:data})}
