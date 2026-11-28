"use strict";

// Test-emulator diagnostics. These assets are excluded from release builds.
(async () => {
    const bg = await browser.runtime.getBackgroundPage();
    const engine = bg.µBlock;
    await engine.isReadyPromise;
    const delay = Number(new URLSearchParams(location.search).get("delay"));
    if (delay > 0 && delay <= 3600) engine.hiddenSettings.selfieDelayInSeconds = delay;
    if (location.hash === "#invalidate") engine.selfieManager.destroy();
    const report = () => {
        document.title = "UBO_TIMING:" + JSON.stringify({
            ready: engine.readyToFilter,
            snapshotReady: !engine.selfieIsInvalid,
            delay: engine.hiddenSettings.selfieDelayInSeconds,
            allReadyAfter: engine.supportStats.allReadyAfter,
        });
    };
    report();
    setInterval(report, 100);
})();
