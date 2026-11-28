"use strict";
// No fingerprint changes unless the user explicitly enables enhanced compatibility.
(() => {
  const port = browser.runtime.connectNative("veilIdentity");
  const config = browser.runtime.connect({ name: "veilIdentityPage" });
  config.onMessage.addListener(message => { if (message.ack) port.postMessage(message); });
  port.onMessage.addListener((choice) => {
    config.postMessage(choice);
    if (!choice.enhanced || choice.id === "default" || choice.id === "custom") return;
    const page = window.wrappedJSObject;
    const nav = page.navigator;
    const id = choice.id;
    const chrome = id.startsWith("chrome_");
    const platform = id.endsWith("windows") ? "Win32" : id === "safari_macos" ? "MacIntel" : id === "safari_ipad" ? "iPad" : id === "safari_iphone" ? "iPhone" : "Linux armv8l";
    const fields = {
      platform, vendor: chrome ? "Google Inc." : id.startsWith("safari_") ? "Apple Computer, Inc." : "",
      oscpu: platform === "Win32" ? "Windows NT 10.0; Win64; x64" : platform === "MacIntel" ? "Intel Mac OS X 10.15" : platform.startsWith("iP") ? platform : "Linux aarch64",
      maxTouchPoints: ["Win32", "MacIntel"].includes(platform) ? 0 : 5,
    };
    for (const [key, value] of Object.entries(fields)) {
      try { Object.defineProperty(nav, key, { configurable: true, get: exportFunction(() => value, page) }); } catch (_) {}
    }
    if (chrome) {
      const mobile = id === "chrome_android";
      const brands = [{ brand: "Not_A Brand", version: "99" }, { brand: "Chromium", version: "142" }, { brand: "Google Chrome", version: "142" }];
      const data = cloneInto({ brands, mobile, platform: mobile ? "Android" : "Windows" }, page);
      const values = { architecture: mobile ? "arm" : "x86", bitness: "64", model: "", platformVersion: mobile ? "10.0.0" : "10.0.0", uaFullVersion: "142.0.0.0", fullVersionList: brands.map(b => ({...b, version:b.version === "99" ? "99.0.0.0" : "142.0.0.0"})), wow64:false };
      data.getHighEntropyValues = exportFunction((hints) => page.Promise.resolve(cloneInto({ brands, mobile, platform: mobile ? "Android" : "Windows", ...Object.fromEntries(Array.from(hints).filter(h => h in values).map(h => [h, values[h]])) }, page)), page);
      data.toJSON = exportFunction(() => cloneInto({brands, mobile, platform: mobile ? "Android" : "Windows"}, page), page);
      try { Object.defineProperty(nav, "userAgentData", {configurable:true, get:exportFunction(() => data, page)}); } catch (_) {}
    }
  });
  port.onDisconnect.addListener(() => config.disconnect());
})();
