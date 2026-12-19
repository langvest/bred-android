package by.langvest.bred.bridge

import org.json.JSONObject

object BridgeShim {
    fun build(version: String): String {
        val versionLiteral = JSONObject.quote(version)
        return """
            (function () {
                'use strict';
                try {
                    if (window.top !== window) return;
                } catch (e) {
                    return;
                }
                if (window.__BRED_NATIVE_SHIM__) return;
                window.__BRED_NATIVE_SHIM__ = true;

                var VERSION = $versionLiteral;
                var BRIDGE_TYPE = 'native';
                var BRIDGE_ID = 'bred-android';
                var nativeBound = false;

                function announce() {
                    try {
                        var root = document.documentElement;
                        if (!root) return false;
                        root.dataset.bredBridgeVersion = VERSION;
                        root.dataset.bredBridgeType = BRIDGE_TYPE;
                        root.dataset.bredBridgeId = BRIDGE_ID;
                        try {
                            window.dispatchEvent(new CustomEvent('BRED_BRIDGE_READY', {
                                detail: { version: VERSION, type: BRIDGE_TYPE, id: BRIDGE_ID }
                            }));
                        } catch (e) {}
                        return true;
                    } catch (e) {
                        return false;
                    }
                }

                function getNative() {
                    try {
                        var bridge = window.BredNativeBridge;
                        return bridge && typeof bridge.postMessage === 'function' ? bridge : null;
                    } catch (e) {
                        return null;
                    }
                }

                function bindNative() {
                    var bridge = getNative();
                    if (!bridge) return null;
                    if (!nativeBound) {
                        nativeBound = true;
                        try {
                            bridge.onmessage = function (event) {
                                try {
                                    var raw = event && event.data;
                                    var msg = typeof raw === 'string' ? JSON.parse(raw) : raw;
                                    if (!msg || msg.kind !== 'response') return;
                                    window.postMessage({
                                        source: 'BRED_BRIDGE',
                                        type: msg.type,
                                        id: msg.id,
                                        ok: !!msg.ok,
                                        data: msg.ok ? msg.data : undefined,
                                        error: msg.ok ? undefined : msg.error
                                    }, window.location.origin);
                                } catch (e) {}
                            };
                        } catch (e) {}
                    }
                    return bridge;
                }

                if (!announce()) {
                    document.addEventListener('DOMContentLoaded', announce, { once: true });
                    var announceTimer = setInterval(function () {
                        if (announce()) clearInterval(announceTimer);
                    }, 50);
                    setTimeout(function () { clearInterval(announceTimer); }, 3000);
                }

                bindNative();
                var bindTimer = setInterval(function () {
                    if (bindNative()) clearInterval(bindTimer);
                }, 50);
                setTimeout(function () { clearInterval(bindTimer); }, 5000);

                window.addEventListener('message', function (event) {
                    if (event.source !== window) return;
                    if (event.origin && event.origin !== window.location.origin) return;
                    var msg = event.data;
                    if (!msg || msg.source !== 'BRED_PWA') return;
                    if (!msg.type || typeof msg.id !== 'string') return;

                    var bridge = bindNative();
                    if (!bridge) return;
                    try {
                        bridge.postMessage(JSON.stringify({
                            kind: 'request',
                            type: msg.type,
                            id: msg.id,
                            payload: msg.payload
                        }));
                    } catch (e) {}
                });
            })();
        """.trimIndent()
    }
}
