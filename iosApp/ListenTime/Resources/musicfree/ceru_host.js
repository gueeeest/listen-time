// CeruMusic v2 / v3 logic runtime adapter for Listen Time QuickJS host.
// Loads single-file .ceru.js plugins (exports.manifest + exports.activate(ctx)),
// adapts registered music providers (v2 flat and v3 grouped), playlist importers, and CrLyric
// into Listen Time's unified 14-method plugin contract.
// Desktop-only plugins without music capabilities are rejected cleanly.
(function () {
    "use strict";
    const g = globalThis;
    const mf = g.__mf || { packages: {} };

    function text(args) {
        return args.map(function (a) {
            if (typeof a === "string") return a;
            if (a instanceof Error) return a.stack || String(a);
            try { return JSON.stringify(a); } catch (e) { return String(a); }
        }).join(" ");
    }

    const _console = {};
    ["log", "info", "warn", "error", "debug"].forEach(function (level) {
        _console[level] = function () {
            g.__mfLog(level === "debug" ? "info" : level, "[Ceru] " + text(Array.prototype.slice.call(arguments)));
        };
    });
    g.console = _console;

    // Minimal lodash subset used by Ceru plugins
    const lodash = {
        trim: function (s) { return String(s == null ? "" : s).trim(); },
        isString: function (v) { return typeof v === "string"; },
        isNumber: function (v) { return typeof v === "number" && !isNaN(v); },
        isPlainObject: function (v) { return !!v && typeof v === "object" && !Array.isArray(v); },
        cloneDeep: function (v) { try { return JSON.parse(JSON.stringify(v)); } catch (e) { return v; } },
        uniqBy: function (arr, fn) {
            const seen = {};
            const out = [];
            (arr || []).forEach(function (item) {
                const key = typeof fn === "function" ? fn(item) : item && item[fn];
                if (!seen[key]) { seen[key] = true; out.push(item); }
            });
            return out;
        },
        get: function (obj, path, fallback) {
            const parts = Array.isArray(path) ? path : String(path || "").split(".");
            let cur = obj;
            for (let i = 0; i < parts.length; i++) {
                if (cur == null) return fallback;
                cur = cur[parts[i]];
            }
            return cur === undefined ? fallback : cur;
        },
        clamp: function (n, min, max) { return Math.min(Math.max(Number(n) || 0, min), max); }
    };

    function b64ToBytes(b64) {
        const bin = g.atob(String(b64 || ""));
        const out = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i) & 0xff;
        return out;
    }

    function bytesToB64(bytes) {
        let bin = "";
        const chunk = 0x8000;
        for (let i = 0; i < bytes.length; i += chunk) {
            bin += String.fromCharCode.apply(null, Array.prototype.slice.call(bytes.subarray(i, i + chunk)));
        }
        return g.btoa(bin);
    }

    function toBytes(input) {
        if (input == null) return new Uint8Array(0);
        if (input instanceof Uint8Array) return input;
        if (ArrayBuffer.isView(input)) return new Uint8Array(input.buffer, input.byteOffset, input.byteLength);
        if (typeof g.TextEncoder === "function") return new g.TextEncoder().encode(String(input));
        const s = unescape(encodeURIComponent(String(input)));
        const out = new Uint8Array(s.length);
        for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
        return out;
    }

    function callCrypto(payload) {
        const res = JSON.parse(g.__lxCrypto(JSON.stringify(payload)));
        if (res.error) throw new Error(res.error);
        if (res.base64 !== undefined) return b64ToBytes(res.base64);
        return res.value;
    }

    function buildUrl(baseURL, path, query) {
        let full = String(path || "");
        if (baseURL && !/^https?:\/\//i.test(full)) {
            const b = String(baseURL).replace(/\/+$/, "");
            const p = full.replace(/^\/+/, "");
            full = p ? b + "/" + p : b;
        }
        if (query && typeof query === "object") {
            const pairs = [];
            Object.keys(query).forEach(function (k) {
                const v = query[k];
                if (v !== undefined && v !== null) pairs.push(encodeURIComponent(k) + "=" + encodeURIComponent(String(v)));
            });
            if (pairs.length) full += (full.indexOf("?") >= 0 ? "&" : "?") + pairs.join("&");
        }
        return full;
    }

    function encodeForm(obj) {
        return Object.keys(obj || {}).map(function (k) {
            return encodeURIComponent(k) + "=" + encodeURIComponent(obj[k] == null ? "" : String(obj[k]));
        }).join("&");
    }

    function createHttpClient(defaults) {
        const base = defaults || {};
        async function doRequest(method, urlOrOpts, maybeOpts) {
            let url = "";
            let opts = {};
            if (typeof urlOrOpts === "string") {
                url = urlOrOpts;
                opts = maybeOpts || {};
            } else {
                opts = urlOrOpts || {};
                url = opts.url || "";
                method = opts.method || method || "GET";
            }
            const headers = Object.assign({}, base.headers || {}, opts.headers || {});
            const fullUrl = buildUrl(opts.baseURL || base.baseURL, url, opts.query || opts.params);
            const req = {
                url: fullUrl,
                method: String(opts.method || method || "GET").toUpperCase(),
                headers: headers,
                timeout: Number(opts.timeout || opts.timeoutMs || base.timeout || base.timeoutMs || 15000),
                binary: opts.responseType === "arraybuffer" || opts.responseType === "binary" || !!opts.binary
            };
            if (opts.json !== undefined) {
                req.body = JSON.stringify(opts.json);
                if (!Object.keys(headers).some(function (k) { return k.toLowerCase() === "content-type"; })) {
                    headers["Content-Type"] = "application/json";
                }
            } else if (opts.form !== undefined) {
                req.body = typeof opts.form === "string" ? opts.form : encodeForm(opts.form);
                if (!Object.keys(headers).some(function (k) { return k.toLowerCase() === "content-type"; })) {
                    headers["Content-Type"] = "application/x-www-form-urlencoded";
                }
            } else if (opts.body !== undefined || opts.data !== undefined) {
                const payload = opts.body !== undefined ? opts.body : opts.data;
                if (typeof payload === "string") {
                    req.body = payload;
                } else if (payload instanceof Uint8Array) {
                    req.bodyBase64 = bytesToB64(payload);
                } else if (payload != null) {
                    req.body = JSON.stringify(payload);
                    if (!Object.keys(headers).some(function (k) { return k.toLowerCase() === "content-type"; })) {
                        headers["Content-Type"] = "application/json";
                    }
                }
            }
            const rawReply = await g.__mfHttp(JSON.stringify(req));
            const reply = JSON.parse(rawReply);
            if (reply.error) throw new Error("HTTP " + reply.error);
            const respHeaders = {};
            (reply.headers || []).forEach(function (pair) {
                const k = String(pair[0] || "").toLowerCase();
                respHeaders[k] = respHeaders[k] ? respHeaders[k] + ", " + pair[1] : String(pair[1] || "");
            });
            const status = reply.status || 0;
            const throwHttpErrors = opts.throwHttpErrors !== undefined
                ? opts.throwHttpErrors
                : (base.throwHttpErrors !== undefined ? base.throwHttpErrors : true);
            let data;
            if (req.binary) {
                data = b64ToBytes(reply.bodyBase64 || "");
            } else {
                const rawText = String(reply.body || "");
                const trimmed = rawText.trim();
                if (opts.responseType === "text") {
                    data = rawText;
                } else if ((trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                    try { data = JSON.parse(trimmed); } catch (e) { data = rawText; }
                } else {
                    data = rawText;
                }
            }
            if (throwHttpErrors && (status < 200 || status >= 300)) {
                const err = new Error("HTTP " + status);
                err.status = status;
                err.response = { status: status, headers: respHeaders, data: data };
                throw err;
            }
            return { status: status, statusCode: status, headers: respHeaders, data: data, body: data };
        }

        return {
            request: function (urlOrOpts, opts) { return doRequest(null, urlOrOpts, opts); },
            get: function (url, opts) { return doRequest("GET", url, opts).then(function (r) { return r.data; }); },
            post: function (url, opts) { return doRequest("POST", url, opts).then(function (r) { return r.data; }); },
            put: function (url, opts) { return doRequest("PUT", url, opts).then(function (r) { return r.data; }); },
            delete: function (url, opts) { return doRequest("DELETE", url, opts).then(function (r) { return r.data; }); },
            head: function (url, opts) { return doRequest("HEAD", url, opts); }
        };
    }

    const rootHttp = createHttpClient({});
    rootHttp.create = function (opts) { return createHttpClient(opts); };

    // Legacy httpFetch bridge for Ceru plugins migrating from v1/LX
    function legacyHttpFetch(url, options) {
        const opts = options || {};
        const promise = rootHttp.request({
            url: url,
            method: opts.method || "GET",
            headers: opts.headers,
            body: opts.body,
            form: opts.form,
            timeout: opts.timeout,
            throwHttpErrors: false
        }).then(function (r) {
            return { statusCode: r.status, headers: r.headers, body: r.data };
        });
        return { promise: promise, cancelHttp: function () {} };
    }

    const hostModules = {
        "lodash": lodash,
        "@ceru/http": rootHttp,
        "@ceru/legacy-http": {
            createLegacyHttpBridge: function () { return { httpFetch: legacyHttpFetch }; },
            httpFetch: legacyHttpFetch
        },
        "@ceru/crypto": {
            md5: function (s) { return callCrypto({ op: "md5", text: String(s || "") }); },
            sha256: function (s) { return callCrypto({ op: "sha256", text: String(s || "") }); },
            sha1: function (s) { return callCrypto({ op: "sha1", text: String(s || "") }); },
            randomBytes: function (n) { return callCrypto({ op: "randomBytes", size: n }); },
            aesEncrypt: function (data, mode, key, iv) {
                return callCrypto({ op: "aesEncrypt", dataBase64: bytesToB64(toBytes(data)), mode: mode, keyBase64: bytesToB64(toBytes(key)), ivBase64: bytesToB64(toBytes(iv)) });
            },
            aesDecrypt: function (data, mode, key, iv) {
                return callCrypto({ op: "aesDecrypt", dataBase64: bytesToB64(toBytes(data)), mode: mode, keyBase64: bytesToB64(toBytes(key)), ivBase64: bytesToB64(toBytes(iv)) });
            }
        },
        "@ceru/compression": {
            inflate: function (data) { return Promise.resolve(callCrypto({ op: "inflate", dataBase64: bytesToB64(toBytes(data)) })); },
            deflate: function (data) { return Promise.resolve(callCrypto({ op: "deflate", dataBase64: bytesToB64(toBytes(data)) })); }
        },
        "@ceru/encoding": {
            toBase64: function (data) { return bytesToB64(toBytes(data)); },
            fromBase64: function (s) { return b64ToBytes(s); }
        },
        "@ceru/tools": { lodash: lodash },
        "@ceru/ui": {
            toast: function () { return Promise.resolve(); },
            notify: function () { return Promise.resolve(); },
            openView: function () { return Promise.resolve(); }
        }
    };

    function _require(name) {
        if (hostModules[name]) return hostModules[name];
        if (mf.packages && mf.packages[name]) {
            const pkg = mf.packages[name];
            const desc = typeof pkg === "object" || typeof pkg === "function"
                ? Object.getOwnPropertyDescriptor(pkg, "default")
                : null;
            if (typeof pkg === "object" && ((desc && !desc.writable) || !Object.isExtensible(pkg))) {
                const clone = Object.assign({}, pkg);
                clone.default = clone;
                return clone;
            }
            try { pkg.default = pkg; } catch (_) {}
            return pkg;
        }
        return {};
    }

    let manifest = null;
    const providers = {};
    const providerOrder = [];
    const importers = {};
    const actions = {};
    const searchCursors = {};
    const sheetCursors = {};
    const detailCursors = {};

    function normalizeOp() {
        return { signal: { aborted: false, addEventListener: function () {}, removeEventListener: function () {} }, deadlineAt: Date.now() + 25000 };
    }

    function readStorageMap() {
        try { return JSON.parse(g.__ceruStorageGet() || "{}"); } catch (e) { return {}; }
    }

    function writeStorageMap(map) {
        try { g.__ceruStorageSet(JSON.stringify(map)); } catch (e) {}
    }

    function buildContext(mfst) {
        const defaultConfig = mfst && mfst.config && typeof mfst.config === "object" ? mfst.config : {};
        const availableDomains = {
            http: { available: true, methods: ["create", "request", "get", "post"] },
            storage: { available: true, methods: ["get", "set", "delete", "keys"] },
            music: { available: true, methods: ["providers"] },
            app: { available: true, methods: ["getInfo"] }
        };
        const grantedPerm = { status: "granted", granted: true };

        const normalizedManifest = Object.assign({}, mfst || {}, {
            contributes: (mfst && (mfst.contributes || mfst.provides)) || {},
            provides: (mfst && (mfst.provides || mfst.contributes)) || {}
        });

        return {
            plugin: {
                id: String(mfst.id || ""),
                name: String(mfst.name || ""),
                version: String(mfst.version || "1.0.0"),
                manifestVersion: Number(mfst.manifestVersion || 2),
                manifest: normalizedManifest
            },
            manifest: normalizedManifest,
            modules: {
                require: _require
            },
            app: {
                getInfo: async function () { return { name: "Listen Time", version: "2.5.0", platform: "android" }; }
            },
            config: {
                get: async function () {
                    let userVars = {};
                    try { userVars = JSON.parse(g.__mfUserVariables() || "{}"); } catch (e) {}
                    return Object.assign({}, defaultConfig, userVars);
                }
            },
            storage: {
                get: async function (key, fallback) {
                    const m = readStorageMap();
                    return m.hasOwnProperty(key) ? m[key] : fallback;
                },
                set: async function (key, value) {
                    const m = readStorageMap();
                    m[key] = value;
                    writeStorageMap(m);
                },
                delete: async function (key) {
                    const m = readStorageMap();
                    delete m[key];
                    writeStorageMap(m);
                },
                keys: async function () { return Object.keys(readStorageMap()); },
                clear: async function () { writeStorageMap({}); }
            },
            log: _console,
            effects: { add: function (d) { return d; } },
            permissions: {
                request: async function () { return grantedPerm; },
                requestGroup: async function () { return grantedPerm; },
                check: async function () { return grantedPerm; },
                getGranted: async function () { return ["network.request", "music.read", "music.control"]; }
            },
            capabilities: {
                get: async function (domain) { return availableDomains[domain] || { available: false, methods: [] }; },
                list: async function () { return availableDomains; }
            },
            http: rootHttp,
            utils: {
                lodash: lodash,
                crypto: hostModules["@ceru/crypto"],
                compression: hostModules["@ceru/compression"],
                encoding: hostModules["@ceru/encoding"]
            },
            playback: {
                failure: function (fault) { return Object.assign({ ok: false }, fault || {}); }
            },
            ui: {
                toast: async function () {},
                notify: async function () {},
                openView: async function () {},
                pluginUpdate: { request: async function () {} },
                views: { on: function () { return function () {}; }, setState: async function () {} }
            },
            events: {
                on: function () { return function () {}; },
                emit: function () {}
            },
            entries: {
                invalidate: async function () {},
                selection: async function () { return { selectedSource: null, selectedProvider: null }; }
            },
            providers: {
                register: function (id, impl) {
                    const key = String(id || (mfst && mfst.id) || "default");
                    providers[key] = impl;
                    if (providerOrder.indexOf(key) < 0) providerOrder.push(key);
                    return function () { delete providers[key]; };
                }
            },
            playlistImporters: {
                register: function (id, impl) {
                    importers[String(id)] = impl;
                    return function () { delete importers[String(id)]; };
                }
            },
            importers: {
                register: function (id, impl) {
                    importers[String(id)] = impl;
                    return function () { delete importers[String(id)]; };
                }
            },
            lyricConverters: {
                register: function () { return function () {}; }
            },
            actions: {
                register: function (id, impl) {
                    const key = String(id || "");
                    if (key && typeof impl === "function") {
                        actions[key] = impl;
                    }
                    return function () { delete actions[key]; };
                }
            },
            hooks: {
                register: function () { return function () {}; },
                invalidate: async function () {}
            },
            accounts: {
                register: function () { return function () {}; }
            }
        };
    }

    function primaryProvider() {
        if (!providerOrder.length) return null;
        return { id: providerOrder[0], impl: providers[providerOrder[0]] };
    }

    function declaredProviders(mfst) {
        if (!mfst) return [];
        const p3 = mfst.provides && Array.isArray(mfst.provides.providers) ? mfst.provides.providers : null;
        const p2 = mfst.contributes && Array.isArray(mfst.contributes.providers) ? mfst.contributes.providers : null;
        return p3 || p2 || [];
    }

    function declaredQualities() {
        const list = declaredProviders(manifest);
        if (list.length && Array.isArray(list[0].qualities) && list[0].qualities.length) {
            return list[0].qualities.map(String);
        }
        return ["128k", "320k", "flac"];
    }

    function mapCeruQuality(requested, available) {
        const avail = Array.isArray(available) && available.length ? available.map(String) : declaredQualities();
        const req = String(requested || "standard").toLowerCase();
        if (avail.indexOf(req) >= 0) return req;
        const tiers = {
            low: ["64k", "96k", "128k", "192k", "320k"],
            standard: ["128k", "192k", "96k", "64k", "320k"],
            high: ["320k", "192k", "flac", "128k"],
            super: ["flac", "flac24bit", "hires", "320k", "192k", "128k"],
            master: ["master", "hires", "dolby", "atmos_plus", "atmos", "flac24bit", "flac", "320k"]
        };
        const order = tiers[req] || tiers.standard;
        for (let i = 0; i < order.length; i++) {
            if (avail.indexOf(order[i]) >= 0) return order[i];
        }
        return avail[avail.length - 1] || "128k";
    }

    function splitArtistTitle(raw) {
        const text = String(raw || "").trim();
        if (!text) return null;
        const m = /^(.+?)\s+[-–—]\s+(.+)$/.exec(text);
        if (!m) return null;
        return { artist: m[1].trim(), title: m[2].trim() };
    }

    function isPlaceholderTitle(s) {
        const t = String(s || "").trim();
        return !t || t === "未知曲目" || t === "未知歌曲" || t === "未知" || t.toLowerCase() === "unknown";
    }

    function isPlaceholderArtist(s) {
        const t = String(s || "").trim();
        return !t || t === "未知" || t === "未知歌手" || t.toLowerCase() === "unknown";
    }

    function trackToMusicItem(item, providerId) {
        if (!item || typeof item !== "object") return null;
        const ref = item.ref || {};
        const meta = item.metadata || {};
        const refData = (ref.data && typeof ref.data === "object") ? ref.data : {};
        const original = (refData.song && typeof refData.song === "object") ? refData.song : {};
        const id = String(ref.id || item.id || item.songmid || original.songmid || original.id || "");
        if (!id) return null;

        let title = String(item.title || item.name || original.name || original.title || "").trim();
        let artists = Array.isArray(meta.artists)
            ? meta.artists.map(function (a) { return typeof a === "string" ? a : (a && (a.name || a.title) || ""); }).filter(Boolean).join(" / ")
            : String(item.subtitle || item.artist || item.singer || original.singer || original.artist || "").trim();

        const rawFileName = original.filename || original.fileName || original.ori_audio_name || refData.filename || item.filename || "";
        if ((isPlaceholderTitle(title) || isPlaceholderArtist(artists)) && rawFileName) {
            const parsed = splitArtistTitle(rawFileName);
            if (parsed) {
                if (isPlaceholderTitle(title) && parsed.title) title = parsed.title;
                if (isPlaceholderArtist(artists) && parsed.artist) artists = parsed.artist;
            } else if (isPlaceholderTitle(title)) {
                title = String(rawFileName).trim();
            }
        }

        const album = meta.album && typeof meta.album === "object"
            ? String(meta.album.title || meta.album.name || original.albumName || "")
            : String(meta.album || item.album || item.albumName || original.albumName || "");
        const albumId = (meta.album && meta.album.id) || original.albumId || refData.albumId || item.albumId || undefined;
        const durationMs = Number(meta.durationMs || item.durationMs || 0);
        const duration = durationMs > 0 ? Math.round(durationMs / 1000) : Number(item.duration || original._interval || 0);
        const hash = meta.hash || original.hash || refData.hash || refData.FileHash || item.hash || undefined;
        const out = {
            id: id,
            songmid: String(original.songmid || id),
            hash: hash,
            title: title,
            artist: artists,
            album: album,
            albumId: albumId ? String(albumId) : undefined,
            albumAudioId: original.albumAudioId || refData.albumAudioId || undefined,
            artwork: String(meta.artworkUrl || item.artworkUrl || item.cover || item.img || original.img || ""),
            duration: duration,
            qualities: Array.isArray(meta.qualities) ? meta.qualities : undefined,
            _ceruRef: ref && ref.id ? ref : { pluginId: manifest.id, providerId: providerId, kind: "track", id: id },
            _ceruProviderId: ref.providerId || providerId
        };
        if (original._types && typeof original._types === "object") out._types = original._types;
        else if (refData._types && typeof refData._types === "object") out._types = refData._types;
        if (Array.isArray(original.types)) out.types = original.types;
        else if (Array.isArray(refData.types)) out.types = refData.types;
        if (original.strMediaMid || refData.strMediaMid) out.strMediaMid = String(original.strMediaMid || refData.strMediaMid);
        if (original.copyrightId || refData.copyrightId) out.copyrightId = String(original.copyrightId || refData.copyrightId);
        if (original.contentId || refData.contentId) out.contentId = String(original.contentId || refData.contentId);
        if (original.lrc) out.lrc = String(original.lrc);
        return out;
    }

    function sheetToMusicSheet(item, providerId) {
        if (!item || typeof item !== "object") return null;
        const ref = item.ref || {};
        const meta = item.metadata || {};
        const pl = item.playlist || {};
        const ch = item.chart || {};
        const id = String(ref.id || item.id || "");
        if (!id) return null;
        return {
            id: id,
            title: String(item.title || item.name || ""),
            artwork: String(pl.artworkUrl || ch.artworkUrl || meta.artworkUrl || item.artworkUrl || item.cover || item.coverImg || item.img || ""),
            artist: String(pl.author || meta.creator || item.subtitle || item.author || item.creator || ""),
            description: String(pl.description || ch.updateFrequency || meta.description || item.description || ""),
            playCount: pl.playCount || meta.playCount || item.playCount || undefined,
            worksNum: pl.trackCount || meta.trackCount || item.trackCount || undefined,
            _ceruRef: ref && ref.id ? ref : { pluginId: manifest.id, providerId: providerId, kind: "playlist", id: id, scope: "provider" }
        };
    }

    function msToLrcTag(ms) {
        const clamped = Math.max(0, Math.round(Number(ms) || 0));
        const minutes = Math.floor(clamped / 60000);
        const seconds = Math.floor((clamped % 60000) / 1000);
        const centis = Math.floor((clamped % 1000) / 10);
        return "[" + (minutes < 10 ? "0" : "") + minutes + ":" + (seconds < 10 ? "0" : "") + seconds + "." + (centis < 10 ? "0" : "") + centis + "]";
    }

    function sanitizeLyricText(value) {
        return String(value == null ? "" : value)
            .replace(/\(\s*-?\d+\s*,\s*-?\d+(?:\s*,\s*-?\d+)?\s*\)/g, "")
            .replace(/<\s*-?\d+\s*,\s*-?\d+(?:\s*,\s*-?\d+)?\s*>/g, "")
            .replace(/^\s*\[\d+\s*,\s*\d+\]\s*/, "")
            .replace(/^\s*-?\d+\s*,\s*-?\d+(?:\s*,\s*-?\d+)?\s*$/, "")
            .trim();
    }

    function sanitizeLyricWord(value) {
        return String(value == null ? "" : value)
            .replace(/\(\s*-?\d+\s*,\s*-?\d+(?:\s*,\s*-?\d+)?\s*\)/g, "")
            .replace(/<\s*-?\d+\s*,\s*-?\d+(?:\s*,\s*-?\d+)?\s*>/g, "")
            .replace(/^\s*\[\d+\s*,\s*\d+\]\s*/, "")
            .replace(/^\s*-?\d+\s*,\s*-?\d+(?:\s*,\s*-?\d+)?\s*$/, "");
    }

    function crLyricToLrc(input) {
        if (!input) return null;
        if (typeof input === "string") {
            const trimmed = input.trim();
            return trimmed ? { rawLrc: trimmed, translation: null } : null;
        }
        const cr = (input.crlyric && typeof input.crlyric === "object")
            ? input.crlyric
            : ((input.document && typeof input.document === "object") ? input.document : input);
        if (typeof cr === "string") {
            const trimmed = cr.trim();
            return trimmed ? { rawLrc: trimmed, translation: null } : null;
        }
        const lines = Array.isArray(cr.lines) ? cr.lines : [];
        if (lines.length) {
            const offsetMs = Number(cr.offsetMs) || 0;
            const mainLines = [];
            const transLines = [];
            let hasTrans = false;
            lines.forEach(function (line) {
                if (!line || typeof line !== "object") return;
                const words = Array.isArray(line.words) ? line.words : [];
                let lineText = "";
                if (words.length) {
                    lineText = words.map(function (w) {
                        return w && typeof w === "object" ? sanitizeLyricWord(w.text) : "";
                    }).join("").trim();
                }
                if (!lineText) {
                    lineText = sanitizeLyricText(line.text);
                }
                if (!lineText) return;
                let startTimeMs = Number(line.startTimeMs);
                if (!isFinite(startTimeMs)) {
                    for (let i = 0; i < words.length; i++) {
                        const ws = Number(words[i] && words[i].startTimeMs);
                        if (isFinite(ws)) { startTimeMs = ws; break; }
                    }
                }
                if (!isFinite(startTimeMs)) startTimeMs = 0;
                const tag = msToLrcTag(Math.max(0, startTimeMs + offsetMs));
                mainLines.push(tag + lineText);

                let transText = "";
                if (Array.isArray(line.translations) && line.translations[0] && line.translations[0].text) {
                    transText = sanitizeLyricText(line.translations[0].text);
                }
                if (!transText && line.translation) {
                    transText = sanitizeLyricText(line.translation);
                }
                if (!transText && words.length) {
                    transText = words.map(function (w) {
                        return w && typeof w === "object" ? sanitizeLyricText(w.translation) : "";
                    }).filter(Boolean).join("");
                }
                if (transText) {
                    hasTrans = true;
                    transLines.push(tag + transText);
                }
            });
            if (mainLines.length) {
                return {
                    rawLrc: mainLines.join("\n"),
                    translation: hasTrans ? transLines.join("\n") : null
                };
            }
        }
        const raw = cr.rawLrc || cr.lyric || cr.plainText || cr.raw || cr.content || cr.text || input.rawLrc || input.lyric || "";
        const trans = cr.translation || cr.tlyric || input.translation || input.tlyric || null;
        const cleanRaw = String(raw || "").trim();
        const cleanTrans = trans ? String(trans).trim() : null;
        if (!cleanRaw && !cleanTrans) return null;
        return { rawLrc: cleanRaw || null, translation: cleanTrans || null };
    }

    function detectMethods() {
        const methods = [];
        const entry = primaryProvider();
        const impl = entry && entry.impl;
        if (impl) {
            const tracks = impl.tracks || {};
            const playlists = impl.playlists || {};
            const charts = impl.charts || {};
            if (typeof tracks.search === "function" || typeof impl.search === "function") methods.push("search");
            if (typeof tracks.resolve === "function" || typeof impl.resolve === "function" || typeof impl.getMusicUrl === "function") {
                methods.push("getMediaSource");
            }
            if (typeof tracks.lyrics === "function" || typeof impl.lyrics === "function" || typeof impl.getLyric === "function") {
                methods.push("getLyric");
            }
            if (typeof tracks.artworkHires === "function" || typeof actions["artwork.get"] === "function") {
                methods.push("getMusicInfo");
            }
            if (typeof playlists.categories === "function" || typeof impl.getPlaylistCategories === "function") {
                methods.push("getRecommendSheetTags");
            }
            if (typeof playlists.list === "function" || typeof impl.getPlaylists === "function") {
                methods.push("getRecommendSheetsByTag");
            }
            if (typeof playlists.get === "function" || typeof impl.getPlaylist === "function") {
                methods.push("getMusicSheetInfo");
            }
            if (typeof charts.list === "function" || typeof impl.getCharts === "function" || typeof impl.charts === "function") {
                methods.push("getTopLists");
            }
            if (typeof charts.getTracks === "function" || typeof impl.getChartTracks === "function") {
                methods.push("getTopListDetail");
            }
        }
        if (typeof actions["comments.hot"] === "function" || typeof actions["comments.get"] === "function") {
            methods.push("getMusicComments");
        }
        if (typeof actions["album.list"] === "function") {
            methods.push("getAlbumInfo");
        }
        if (Object.keys(importers).length > 0) {
            methods.push("importMusicSheet");
        }
        return methods;
    }

    function detectSearchTypes() {
        const entry = primaryProvider();
        const impl = entry && entry.impl;
        if (!impl) return [];
        const types = [];
        if ((impl.tracks && typeof impl.tracks.search === "function") || typeof impl.search === "function") {
            types.push("music");
        }
        if ((impl.playlists && typeof impl.playlists.search === "function") || typeof impl.searchPlaylists === "function") {
            types.push("sheet");
        }
        return types;
    }

    function extractConfigVariables(mfst) {
        const cfg = mfst && mfst.config;
        if (!cfg || typeof cfg !== "object") return [];
        return Object.keys(cfg).filter(function (k) {
            const v = cfg[k];
            return typeof v === "string" || typeof v === "number" || typeof v === "boolean";
        }).map(function (k) {
            return { key: k, name: k, hint: String(cfg[k] || "") };
        });
    }

    g.__mfLoad = async function () {
        const code = g.__mfSource();
        const module = { exports: {} };
        const result = { error: null, protocol: "ceru", role: "catalog" };
        try {
            Function("'use strict';\nreturn function(require, module, exports, console, URL) {\n" + code + "\n}")()(
                _require, module, module.exports, _console, g.URL
            );
            const exported = module.exports || {};
            manifest = exported.manifest || (exported.default && exported.default.manifest) || null;
            const mv = manifest && Number(manifest.manifestVersion);
            if (!manifest || (mv !== 2 && mv !== 3)) {
                result.error = "cannot_parse";
                result.message = "Missing Ceru v2/v3 manifest";
            } else {
                const activate = exported.activate || (typeof exported.default === "function" ? exported.default : null);
                if (typeof activate === "function") {
                    const ctx = buildContext(manifest);
                    await activate(ctx);
                }
            }
        } catch (e) {
            result.error = "cannot_parse";
            result.message = String(e && e.message || e);
        }

        const methods = detectMethods();
        if (!result.error && methods.length === 0) {
            // Valid Ceru plugin, but contains no music providers or importers (e.g. desktop UI skin / sidebar tool).
            result.error = "unsupported_desktop";
            result.message = "Plugin provides desktop UI only and no music capabilities";
        }

        const declared = declaredProviders(manifest);
        const declaredCatalog = declared.some(function (p) {
            const ps = Array.isArray(p && p.protocols) ? p.protocols : [];
            return ps.some(function (proto) {
                return proto.indexOf("search") >= 0 || proto.indexOf("charts") >= 0 || proto.indexOf("playlists") >= 0;
            });
        });
        const hasCatalog = methods.some(function (m) {
            return m === "search" || m === "getRecommendSheetsByTag" || m === "getTopLists" || m === "importMusicSheet";
        }) || (!!result.error && declaredCatalog);
        result.role = hasCatalog ? "catalog" : "resolver";
        result.platform = manifest && manifest.id ? String(manifest.id) : null;
        result.displayName = manifest && manifest.name ? String(manifest.name) : result.platform;
        result.version = manifest && manifest.version ? String(manifest.version) : null;
        result.author = manifest && manifest.author ? String(manifest.author) : null;
        result.description = manifest && manifest.description ? String(manifest.description) : null;
        result.methods = methods;
        result.userVariables = extractConfigVariables(manifest);
        const searchTypes = detectSearchTypes();
        if (searchTypes.length) {
            result.supportedSearchType = searchTypes;
            result.defaultSearchType = searchTypes[0];
        }
        // Report resolver capabilities and human-readable provider names for all declared providers
        if (declared.length) {
            result.providerNames = {};
            declared.forEach(function (p) {
                const pid = String(p && p.id || "");
                const pname = String(p && p.name || "");
                if (pid && pname) result.providerNames[pid] = pname;
            });
        }
        if (methods.indexOf("getMediaSource") >= 0 && declared.length) {
            result.resolverSources = {};
            declared.forEach(function (p) {
                const pid = String(p.id || "");
                const qs = Array.isArray(p.qualities) && p.qualities.length ? p.qualities.map(String) : ["128k", "320k", "flac"];
                if (pid) result.resolverSources[pid] = qs;
            });
        }
        return JSON.stringify(result);
    };

    g.__mfCall = async function (method, argsJson) {
        const args = JSON.parse(argsJson || "[]");
        const entry = primaryProvider();
        const impl = entry && entry.impl;
        const pid = entry ? entry.id : (manifest ? manifest.id : "");
        const op = normalizeOp();

        if (method === "search") {
            if (!impl) return JSON.stringify({ missing: true });
            const query = String(args[0] || "");
            const page = Number(args[1] || 1);
            const type = String(args[2] || "music");
            const cursorKey = type + ":" + query;
            const cursor = page <= 1 ? undefined : searchCursors[cursorKey];

            if (type === "sheet") {
                const fn = (impl.playlists && impl.playlists.search) || impl.searchPlaylists;
                if (typeof fn !== "function") return JSON.stringify({ value: { isEnd: true, data: [] } });
                const res = await fn({ query: query, cursor: cursor, page: page, limit: 20 }, op);
                const items = ((res && res.items) || []).map(function (it) { return sheetToMusicSheet(it, pid); }).filter(Boolean);
                searchCursors[cursorKey] = res && res.nextCursor || null;
                return JSON.stringify({ value: { isEnd: !(res && res.nextCursor), data: items } });
            }

            const fn = (impl.tracks && impl.tracks.search) || impl.search;
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const res = await fn({ query: query, kinds: ["track"], filters: {}, cursor: cursor, page: page, limit: 25 }, op);
            const items = ((res && res.items) || []).map(function (it) { return trackToMusicItem(it, pid); }).filter(Boolean);
            searchCursors[cursorKey] = res && res.nextCursor || null;
            return JSON.stringify({ value: { isEnd: !(res && res.nextCursor), data: items } });
        }

        if (method === "getMediaSource") {
            if (!impl) return JSON.stringify({ missing: true });
            const song = args[0] || {};
            const quality = args[1] || "standard";
            const fn = (impl.tracks && impl.tracks.resolve) || impl.resolve || impl.getMusicUrl;
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const ref = song._ceruRef || { pluginId: manifest.id, providerId: pid, kind: "track", id: String(song.id || song.songmid || "") };
            const targetQuality = mapCeruQuality(quality, song.qualities || declaredQualities());
            let res;
            try {
                res = await fn(ref, targetQuality, op);
            } catch (e) {
                // Some v2 implementations take ({ ref, quality }) object
                res = await fn({ ref: ref, quality: targetQuality }, op);
            }
            if (!res || res.ok === false || !res.url) return JSON.stringify({ value: null });
            return JSON.stringify({
                value: {
                    url: String(res.url),
                    headers: res.requestHeaders || res.headers || {},
                    quality: targetQuality
                }
            });
        }

        if (method === "getLyric") {
            if (!impl) return JSON.stringify({ missing: true });
            const song = args[0] || {};
            const fn = (impl.tracks && impl.tracks.lyrics) || impl.lyrics || impl.getLyric;
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const ref = song._ceruRef || { pluginId: manifest.id, providerId: pid, kind: "track", id: String(song.id || song.songmid || "") };
            const res = await fn(ref, op);
            return JSON.stringify({ value: crLyricToLrc(res) });
        }

        if (method === "getRecommendSheetTags") {
            if (!impl) return JSON.stringify({ missing: true });
            const fn = (impl.playlists && impl.playlists.categories) || impl.getPlaylistCategories;
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const res = await fn(op);
            const rawItems = res && Array.isArray(res.items) ? res.items : null;
            const groups = [];
            const pinned = [];
            if (rawItems) {
                const byGroup = {};
                const groupOrder = [];
                rawItems.forEach(function (item) {
                    if (!item) return;
                    const ref = item.ref || {};
                    const id = String(ref.id || item.id || item.name || item.title || "");
                    const title = String(item.title || item.name || "");
                    if (!id || !title) return;
                    const tag = { id: id, title: title, _ceruRef: ref && ref.id ? ref : { pluginId: manifest.id, providerId: pid, kind: "playlist-category", id: id, scope: "provider" } };
                    const groupName = String((item.extensions && item.extensions.group) || item.subtitle || (manifest && manifest.name) || "");
                    if (item.extensions && item.extensions.hot) pinned.push(tag);
                    if (!byGroup[groupName]) {
                        byGroup[groupName] = [];
                        groupOrder.push(groupName);
                    }
                    byGroup[groupName].push(tag);
                });
                groupOrder.forEach(function (gName) {
                    if (byGroup[gName].length) groups.push({ title: gName, data: byGroup[gName] });
                });
                if (!pinned.length) {
                    rawItems.slice(0, 8).forEach(function (item) {
                        const ref = item && item.ref || {};
                        const id = String(ref.id || (item && (item.id || item.name || item.title)) || "");
                        const title = String((item && (item.title || item.name)) || "");
                        if (id && title) pinned.push({ id: id, title: title, _ceruRef: ref && ref.id ? ref : { pluginId: manifest.id, providerId: pid, kind: "playlist-category", id: id, scope: "provider" } });
                    });
                }
            } else {
                const rawGroups = Array.isArray(res) ? res : ((res && (res.groups || res.categories || res.data)) || []);
                rawGroups.forEach(function (grp) {
                    if (!grp) return;
                    if (Array.isArray(grp.items || grp.tags || grp.children)) {
                        const list = (grp.items || grp.tags || grp.children).map(function (t) {
                            const ref = t.ref || {};
                            return { id: String(ref.id || t.id || t.name || t.title || ""), title: String(t.title || t.name || ""), _ceruRef: ref };
                        }).filter(function (t) { return t.id; });
                        if (list.length) groups.push({ title: String(grp.title || grp.name || ""), data: list });
                    } else {
                        const ref = grp.ref || {};
                        const tag = { id: String(ref.id || grp.id || grp.name || grp.title || ""), title: String(grp.title || grp.name || ""), _ceruRef: ref };
                        if (tag.id) pinned.push(tag);
                    }
                });
            }
            return JSON.stringify({ value: { pinned: pinned.slice(0, 8), data: groups } });
        }

        if (method === "getRecommendSheetsByTag") {
            if (!impl) return JSON.stringify({ missing: true });
            const fn = (impl.playlists && impl.playlists.list) || impl.getPlaylists;
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const tag = args[0] || {};
            const page = Number(args[1] || 1);
            const key = String(tag.id || "default");
            const cursor = page <= 1 ? "1" : (sheetCursors[key] || String(page));
            let tagRef = tag._ceruRef && tag._ceruRef.id
                ? tag._ceruRef
                : { pluginId: manifest.id, providerId: pid, kind: "playlist-category", id: String(tag.id || "hot"), scope: "provider" };
            let res = await fn(tagRef, cursor, op);
            let items = ((res && res.items) || []).map(function (it) { return sheetToMusicSheet(it, pid); }).filter(Boolean);
            // Some Ceru v3 providers (e.g. Migu) require a real category ref from playlists.categories() for the default tab.
            if (!items.length && page <= 1 && !tag.id) {
                const catFn = (impl.playlists && impl.playlists.categories) || impl.getPlaylistCategories;
                if (typeof catFn === "function") {
                    try {
                        const cats = await catFn(op);
                        const first = cats && Array.isArray(cats.items) && cats.items[0];
                        if (first && first.ref) {
                            res = await fn(first.ref, "1", op);
                            items = ((res && res.items) || []).map(function (it) { return sheetToMusicSheet(it, pid); }).filter(Boolean);
                        }
                    } catch (e) {}
                }
            }
            sheetCursors[key] = res && res.nextCursor || null;
            return JSON.stringify({ value: { isEnd: !(res && res.nextCursor), data: items } });
        }

        if (method === "getMusicSheetInfo") {
            if (!impl) return JSON.stringify({ missing: true });
            const fn = (impl.playlists && impl.playlists.get) || impl.getPlaylist;
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const sheet = args[0] || {};
            const page = Number(args[1] || 1);
            const key = "sheet:" + String(sheet.id || "");
            const cursor = page <= 1 ? undefined : (detailCursors[key] || String(page));
            const ref = sheet._ceruRef || { pluginId: manifest.id, providerId: pid, kind: "playlist", id: String(sheet.id || ""), scope: "provider" };
            const res = await fn(ref, cursor, op);
            const trackItems = (res && (res.tracks && res.tracks.items || res.items || res.musicList)) || [];
            const songs = trackItems.map(function (it) { return trackToMusicItem(it, pid); }).filter(Boolean);
            const nextCursor = (res && res.tracks && res.tracks.nextCursor) || (res && res.nextCursor) || null;
            detailCursors[key] = nextCursor;
            let sheetItem = null;
            if (res && (res.playlist || res.item || res.name)) {
                if (res.item) {
                    sheetItem = sheetToMusicSheet(res.item, pid);
                } else {
                    const pl = res.playlist || {};
                    sheetItem = sheetToMusicSheet({
                        id: String(sheet.id || ""),
                        title: String(res.name || pl.title || sheet.title || ""),
                        playlist: pl,
                        ref: ref
                    }, pid);
                }
            }
            return JSON.stringify({ value: { isEnd: !nextCursor, sheetItem: sheetItem, musicList: songs } });
        }

        if (method === "getTopLists") {
            if (!impl) return JSON.stringify({ missing: true });
            const fn = (impl.charts && impl.charts.list) || impl.getCharts || impl.charts;
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const res = await fn(op);
            const raw = Array.isArray(res) ? res : ((res && (res.items || res.groups || res.data)) || []);
            const groups = [];
            const flat = [];
            raw.forEach(function (it) {
                if (it && Array.isArray(it.items || it.charts || it.data)) {
                    const list = (it.items || it.charts || it.data).map(function (c) {
                        const s = sheetToMusicSheet(c, pid);
                        if (s && s._ceruRef) s._ceruRef.kind = c.ref && c.ref.kind || "chart";
                        return s;
                    }).filter(Boolean);
                    if (list.length) groups.push({ title: String(it.title || it.name || ""), data: list });
                } else {
                    const s = sheetToMusicSheet(it, pid);
                    if (s) {
                        if (s._ceruRef) s._ceruRef.kind = (it.ref && it.ref.kind) || "chart";
                        flat.push(s);
                    }
                }
            });
            if (flat.length) groups.unshift({ title: manifest && manifest.name ? String(manifest.name) : "", data: flat });
            return JSON.stringify({ value: groups });
        }

        if (method === "getTopListDetail") {
            if (!impl) return JSON.stringify({ missing: true });
            const fn = (impl.charts && impl.charts.getTracks) || impl.getChartTracks;
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const sheet = args[0] || {};
            const page = Number(args[1] || 1);
            const key = "chart:" + String(sheet.id || "");
            const cursor = page <= 1 ? undefined : (detailCursors[key] || String(page));
            const ref = sheet._ceruRef || { pluginId: manifest.id, providerId: pid, kind: "chart", id: String(sheet.id || ""), scope: "provider" };
            const res = await fn(ref, cursor, op);
            const trackItems = (res && (res.items || res.tracks && res.tracks.items)) || [];
            const songs = trackItems.map(function (it) { return trackToMusicItem(it, pid); }).filter(Boolean);
            const nextCursor = (res && (res.nextCursor || res.tracks && res.tracks.nextCursor)) || null;
            detailCursors[key] = nextCursor;
            return JSON.stringify({ value: { isEnd: !nextCursor, musicList: songs } });
        }

        if (method === "getMusicInfo") {
            const song = args[0] || {};
            const ref = song._ceruRef || { pluginId: manifest.id, providerId: pid, kind: "track", id: String(song.id || song.songmid || ""), scope: "provider" };
            const songPayload = {
                songmid: String(song.songmid || song.id || ""),
                hash: song.hash || undefined,
                name: String(song.title || ""),
                singer: String(song.artist || ""),
                albumName: String(song.album || ""),
                albumId: String(song.albumId || ""),
                img: String(song.artwork || ""),
                source: ref.providerId || pid,
                pluginResource: ref
            };
            let artwork = String(song.artwork || "");
            if (impl && impl.tracks && typeof impl.tracks.artworkHires === "function") {
                try {
                    const hires = await impl.tracks.artworkHires(ref, { song: songPayload, artworkUrl: artwork, targetSize: 800 }, op);
                    if (typeof hires === "string" && hires) artwork = hires;
                } catch (e) {}
            }
            if ((!artwork || artwork === String(song.artwork || "")) && typeof actions["artwork.get"] === "function") {
                try {
                    const fresh = await actions["artwork.get"]({ source: ref.providerId || pid, song: songPayload }, op);
                    if (typeof fresh === "string" && fresh) artwork = fresh;
                } catch (e) {}
            }
            if (artwork && artwork !== String(song.artwork || "")) {
                return JSON.stringify({ value: { artwork: artwork } });
            }
            return JSON.stringify({ value: null });
        }

        if (method === "getMusicComments") {
            const song = args[0] || {};
            const page = Number(args[1] || 1);
            const ref = song._ceruRef || { pluginId: manifest.id, providerId: pid, kind: "track", id: String(song.id || song.songmid || ""), scope: "provider" };
            const songPayload = {
                songmid: String(song.songmid || song.id || ""),
                hash: song.hash || undefined,
                name: String(song.title || ""),
                singer: String(song.artist || ""),
                albumName: String(song.album || ""),
                albumId: String(song.albumId || ""),
                source: ref.providerId || pid,
                pluginResource: ref
            };
            const fn = (page <= 1 && typeof actions["comments.hot"] === "function")
                ? actions["comments.hot"]
                : (actions["comments.get"] || actions["comments.hot"]);
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const res = await fn({ source: ref.providerId || pid, song: songPayload, page: page, limit: 20 }, op);
            const rawList = (res && (res.comments || res.list || res.data)) || (Array.isArray(res) ? res : []);
            function mapComment(c) {
                if (!c || typeof c !== "object") return null;
                const textVal = String(c.text || c.content || c.comment || "").trim();
                if (!textVal) return null;
                const repliesRaw = Array.isArray(c.reply) ? c.reply : (Array.isArray(c.replies) ? c.replies : []);
                return {
                    id: c.id != null ? String(c.id) : null,
                    nickName: String(c.userName || c.nickName || c.nickname || (c.user && (c.user.name || c.user.nickname)) || ""),
                    avatar: c.avatar || (c.user && c.user.avatar) || null,
                    comment: textVal,
                    like: c.likedCount != null ? Number(c.likedCount) : (c.like != null ? Number(c.like) : null),
                    createAt: c.time != null ? Number(c.time) : (c.createAt != null ? Number(c.createAt) : null),
                    location: c.location || null,
                    replies: repliesRaw.map(mapComment).filter(Boolean)
                };
            }
            const items = rawList.map(mapComment).filter(Boolean);
            const maxPage = res && Number(res.maxPage || 0);
            const isEnd = maxPage > 0 ? page >= maxPage : items.length < 20;
            return JSON.stringify({ value: { isEnd: isEnd, data: items } });
        }

        if (method === "getAlbumInfo") {
            if (typeof actions["album.list"] !== "function") return JSON.stringify({ missing: true });
            const album = args[0] || {};
            const page = Number(args[1] || 1);
            const songRef = album._songRaw || album;
            const ref = songRef._ceruRef || { pluginId: manifest.id, providerId: pid, kind: "track", id: String(songRef.id || songRef.songmid || ""), scope: "provider" };
            const songPayload = {
                songmid: String(songRef.songmid || songRef.id || ""),
                hash: songRef.hash || undefined,
                name: String(songRef.title || ""),
                singer: String(songRef.artist || ""),
                albumName: String(album.title || songRef.album || ""),
                albumId: String(album.id || songRef.albumId || ""),
                source: ref.providerId || pid,
                pluginResource: ref
            };
            const res = await actions["album.list"]({ source: ref.providerId || pid, song: songPayload, page: page, limit: 30 }, op);
            const rawTracks = (res && (res.list || res.items || (res.tracks && res.tracks.items))) || (Array.isArray(res) ? res : []);
            const songs = rawTracks.map(function (it) {
                if (it && it.ref && it.metadata) return trackToMusicItem(it, pid);
                return trackToMusicItem({
                    id: it.songmid || it.id || it.hash || "",
                    title: it.name || it.title || "",
                    artist: it.singer || it.artist || "",
                    album: it.albumName || album.title || "",
                    albumId: it.albumId || album.id || "",
                    artwork: it.img || it.picUrl || album.artwork || "",
                    duration: it._interval || 0,
                    hash: it.hash,
                    ref: it.pluginResource || { pluginId: manifest.id, providerId: pid, kind: "track", id: String(it.songmid || it.id || it.hash || ""), scope: "provider", data: { song: it } }
                }, pid);
            }).filter(Boolean);
            const info = (res && res.info) || {};
            const albumItem = {
                id: String(album.id || info.id || ""),
                title: String(info.name || info.title || album.title || ""),
                artist: String(info.author || info.singer || album.artist || ""),
                artwork: String(info.img || info.artworkUrl || album.artwork || ""),
                description: String(info.desc || info.description || album.description || ""),
                worksNum: Number(res && res.total || songs.length) || undefined
            };
            const total = Number(res && res.total || 0);
            const isEnd = total > 0 ? page * 30 >= total : songs.length < 30;
            return JSON.stringify({ value: { isEnd: isEnd, albumItem: albumItem, musicList: songs } });
        }

        if (method === "importMusicSheet") {
            const ids = Object.keys(importers);
            if (!ids.length) return JSON.stringify({ missing: true });
            const imp = importers[ids[0]];
            const url = String(args[0] || "");
            const fn = imp && (imp.getTracks || imp.parse);
            if (typeof fn !== "function") return JSON.stringify({ missing: true });
            const res = await fn({ value: url, limit: 200 }, op);
            const trackItems = (res && (res.items || res.tracks)) || (Array.isArray(res) ? res : []);
            const songs = trackItems.map(function (it) { return trackToMusicItem(it, pid); }).filter(Boolean);
            const title = res && (res.title || res.name || (res.playlist && res.playlist.title)) || null;
            return JSON.stringify({ value: { targetSheetItem: title ? { title: String(title) } : null, musicList: songs } });
        }

        return JSON.stringify({ missing: true });
    };
})();
