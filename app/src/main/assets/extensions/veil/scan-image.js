/* Runs in the image's document, including frames. No standalone HTTP client or cookie copying. */
(() => {
  const port = browser.runtime.connectNative("veilScan");
  const active = new Map();
  const maxBytes = 24 * 1024 * 1024;
  port.onMessage.addListener(async (message) => {
    if (message.type === "cancel") {
      active.get(message.id)?.abort();
      active.delete(message.id);
      return;
    }
    if (message.type !== "read") return;
    // Only the frame that owns the long-pressed image may fetch it.
    const image = Array.from(document.images).find((img) =>
      img.currentSrc === message.url || img.src === message.url);
    if (!image) return;
    const controller = new AbortController();
    active.set(message.id, controller);
    const send = (type, extra = {}) => port.postMessage({ id: message.id, type, ...extra });
    try {
      const url = new URL(message.url, document.baseURI);
      if (!["http:", "https:", "blob:", "data:"].includes(url.protocol)) throw new Error("scheme");
      // Content-script fetch carries this document's origin attributes (including its container).
      const response = await fetch(url.href, {
        credentials: "include", cache: "no-store", signal: controller.signal,
      });
      if (!response.ok || Number(response.headers.get("content-length")) > maxBytes) throw new Error("response");
      const reader = response.body.getReader();
      let count = 0;
      try {
        while (true) {
          const { value, done } = await reader.read();
          if (done) break;
          count += value.length;
          if (count > maxBytes) throw new Error("size");
          for (let start = 0; start < value.length; start += 32768) {
            const part = value.subarray(start, start + 32768);
            send("chunk", { data: btoa(String.fromCharCode(...part)) });
          }
        }
      } finally { await reader.cancel(); }
      send("done");
    } catch (_) {
      if (!controller.signal.aborted) send("error");
    } finally { active.delete(message.id); }
  });
  port.onDisconnect.addListener(() => {
    active.forEach((controller) => controller.abort());
    active.clear();
  });
})();
