"use strict";
(() => {
  const choices = new Map();
  const hosts = new Map();
  let defaults = {}, sites = {};
  let listening = false;
  const filter = {urls:["http://*/*", "https://*/*"]};
  function headers(d) {
    if (d.tabId < 0) return {}; // Anonymous preview/download requests already carry their captured identity.
    const host = hosts.get(d.tabId) || "";
    const local = choices.get(d.tabId);
    const choice = local?.host === host ? local : (!d.incognito && sites[host] || defaults);
    if (!choice?.enhanced || !choice.id.startsWith("chrome_")) return {};
    const ua = (d.requestHeaders || []).find(h => h.name.toLowerCase() === "user-agent")?.value || "";
    if (!ua.includes("Chrome/142.")) return {};
    const added = {
      "Sec-CH-UA": '"Not_A Brand";v="99", "Chromium";v="142", "Google Chrome";v="142"',
      "Sec-CH-UA-Mobile": choice.id === "chrome_android" ? "?1" : "?0",
      "Sec-CH-UA-Platform": choice.id === "chrome_android" ? '"Android"' : '"Windows"',
    };
    return {requestHeaders:[...(d.requestHeaders || []).filter(h => !Object.keys(added).some(k => k.toLowerCase() === h.name.toLowerCase())), ...Object.entries(added).map(([name,value]) => ({name,value}))]};
  }
  function navigation(d) { if (d.type === "main_frame") { try { hosts.set(d.tabId,new URL(d.url).hostname); } catch (_) {} } }
  function sync() {
    const needed = [defaults,...Object.values(sites),...choices.values()].some(c => c.enhanced && c.id?.startsWith("chrome_"));
    if (needed && !listening) {
      browser.webRequest.onBeforeRequest.addListener(navigation,filter);
      browser.webRequest.onBeforeSendHeaders.addListener(headers, filter, ["blocking", "requestHeaders"]);
    }
    if (!needed && listening) {
      browser.webRequest.onBeforeRequest.removeListener(navigation);
      browser.webRequest.onBeforeSendHeaders.removeListener(headers);
    }
    listening = needed;
  }
  browser.runtime.onConnect.addListener(port => {
    if (port.name !== "veilIdentityPage" || !port.sender.tab) return;
    const id = port.sender.tab.id;
    port.onMessage.addListener(choice => {
      if (port.sender.frameId !== 0) return;
      choices.set(id,choice); hosts.set(id,choice.host || ""); sync();
      if (choice.token) port.postMessage({ack:choice.token});
    });
  });
  handlers.identitySettings = async message => { defaults = message.defaultChoice || {}; sites = message.sites || {}; sync(); return {}; };
  browser.tabs.onRemoved.addListener(id => { choices.delete(id); hosts.delete(id); sync(); });
})();
