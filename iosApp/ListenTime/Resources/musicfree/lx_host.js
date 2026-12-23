// LX Music custom source runtime adapter for Listen Time QuickJS host.
// Exposes globalThis.lx (EVENT_NAMES, on, send, request, utils, version, env, currentScriptInfo)
// and translates LX actions (musicUrl, lyric, pic, search) into Listen Time's unified plugin contract.
(function () {
    "use strict";
    const g = globalThis;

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
            g.__mfLog(level === "debug" ? "info" : level, "[LX] " + text(Array.prototype.slice.call(arguments)));
        };
    });
    g.console = _console;

    // Minimal Buffer / Uint8Array helpers compatible with LX utils.buffer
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

    function hexToBytes(hex) {
        const clean = String(hex || "").replace(/\s+/g, "");
        const len = Math.floor(clean.length / 2);
        const out = new Uint8Array(len);
        for (let i = 0; i < len; i++) out[i] = parseInt(clean.substr(i * 2, 2), 16) || 0;
        return out;
    }

    function bytesToHex(bytes) {
        let out = "";
        for (let i = 0; i < bytes.length; i++) {
            const h = bytes[i].toString(16);
            out += h.length === 1 ? "0" + h : h;
        }
        return out;
    }

    function utf8ToBytes(str) {
        if (typeof g.TextEncoder === "function") return new g.TextEncoder().encode(String(str || ""));
        const s = unescape(encodeURIComponent(String(str || "")));
        const out = new Uint8Array(s.length);
        for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
        return out;
    }

    function bytesToUtf8(bytes) {
        if (typeof g.TextDecoder === "function") return new g.TextDecoder("utf-8").decode(bytes);
        let s = "";
        for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
        try { return decodeURIComponent(escape(s)); } catch (e) { return s; }
    }

    function toBytes(input, encoding) {
        if (input == null) return new Uint8Array(0);
        if (input instanceof Uint8Array) return input;
        if (ArrayBuffer.isView(input)) return new Uint8Array(input.buffer, input.byteOffset, input.byteLength);
        if (input instanceof ArrayBuffer) return new Uint8Array(input);
        if (Array.isArray(input)) return new Uint8Array(input);
        const str = String(input);
        const enc = String(encoding || "utf8").toLowerCase().replace("-", "");
        if (enc === "base64") return b64ToBytes(str);
        if (enc === "hex") return hexToBytes(str);
        return utf8ToBytes(str);
    }

    function bufToString(buf, format) {
        const bytes = toBytes(buf);
        const enc = String(format || "utf8").toLowerCase().replace("-", "");
        if (enc === "base64") return bytesToB64(bytes);
        if (enc === "hex") return bytesToHex(bytes);
        return bytesToUtf8(bytes);
    }

    function wrapBuf(bytes) {
        const u8 = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
        u8.toString = function (enc) { return bufToString(u8, enc || "utf8"); };
        return u8;
    }

    if (typeof g.Buffer === "undefined") {
        g.Buffer = {
            from: function (input, encoding) { return wrapBuf(toBytes(input, encoding)); },
            isBuffer: function (obj) { return obj instanceof Uint8Array; },
            concat: function (list) {
                let total = 0;
                const parts = (list || []).map(function (item) { const b = toBytes(item); total += b.length; return b; });
                const out = new Uint8Array(total);
                let offset = 0;
                parts.forEach(function (b) { out.set(b, offset); offset += b.length; });
                return wrapBuf(out);
            },
            alloc: function (size) { return wrapBuf(new Uint8Array(size || 0)); }
        };
    }

    function callCrypto(payload) {
        const res = JSON.parse(g.__lxCrypto(JSON.stringify(payload)));
        if (res.error) throw new Error(res.error);
        if (res.base64 !== undefined) return wrapBuf(b64ToBytes(res.base64));
        return res.value;
    }

    // Parse LX JSDoc header (@name, @description, @version, @author, @homepage)
    function parseHeader(code) {
        const match = /^\/\*\*([\s\S]*?)\*\//.exec(String(code || "").trimStart());
        const info = { name: "", description: "", version: "", author: "", homepage: "" };
        if (!match) return info;
        match[1].split(/\r?\n/).forEach(function (line) {
            const m = /^\s*\*?\s*@(\w+)\s+(.+?)\s*$/.exec(line);
            if (m && info.hasOwnProperty(m[1])) info[m[1]] = m[2];
        });
        return info;
    }

    function encodeForm(obj) {
        return Object.keys(obj || {}).map(function (k) {
            return encodeURIComponent(k) + "=" + encodeURIComponent(obj[k] == null ? "" : String(obj[k]));
        }).join("&");
    }

    // LX HTTP bridge: request(url, options, callback) -> cancelFn
    function lxRequest(url, options, callback) {
        let opts = options;
        let cb = callback;
        if (typeof options === "function") {
            cb = options;
            opts = {};
        }
        opts = opts || {};
        let cancelled = false;
        const headers = {};
        if (opts.headers && typeof opts.headers === "object") {
            Object.keys(opts.headers).forEach(function (k) {
                const v = opts.headers[k];
                if (v !== undefined && v !== null) headers[k] = String(v);
            });
        }
        const req = {
            url: String(url || ""),
            method: String(opts.method || "GET").toUpperCase(),
            headers: headers,
            timeout: typeof opts.timeout === "number" && opts.timeout > 0 ? Math.min(opts.timeout, 60000) : 30000,
            binary: !!opts.binary
        };
        if (opts.body !== undefined && opts.body !== null) {
            if (typeof opts.body === "string") {
                req.body = opts.body;
            } else if (opts.body instanceof Uint8Array) {
                req.bodyBase64 = bytesToB64(opts.body);
            } else {
                req.body = JSON.stringify(opts.body);
                if (!Object.keys(headers).some(function (k) { return k.toLowerCase() === "content-type"; })) {
                    headers["Content-Type"] = "application/json";
                }
            }
        } else if (opts.form && typeof opts.form === "object") {
            req.body = encodeForm(opts.form);
            if (!Object.keys(headers).some(function (k) { return k.toLowerCase() === "content-type"; })) {
                headers["Content-Type"] = "application/x-www-form-urlencoded";
            }
        } else if (opts.formData && typeof opts.formData === "object") {
            req.body = encodeForm(opts.formData);
            if (!Object.keys(headers).some(function (k) { return k.toLowerCase() === "content-type"; })) {
                headers["Content-Type"] = "application/x-www-form-urlencoded";
            }
        }

        g.__mfHttp(JSON.stringify(req)).then(function (rawReply) {
            if (cancelled || typeof cb !== "function") return;
            const reply = JSON.parse(rawReply);
            if (reply.error) {
                cb(new Error(reply.error), null, null);
                return;
            }
            const respHeaders = {};
            (reply.headers || []).forEach(function (pair) {
                const k = String(pair[0] || "").toLowerCase();
                respHeaders[k] = respHeaders[k] ? respHeaders[k] + ", " + pair[1] : String(pair[1] || "");
            });
            let body;
            let rawText = "";
            if (req.binary) {
                body = wrapBuf(b64ToBytes(reply.bodyBase64 || ""));
            } else {
                rawText = String(reply.body || "");
                const trimmed = rawText.trim();
                if ((trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                    try { body = JSON.parse(trimmed); } catch (e) { body = rawText; }
                } else {
                    body = rawText;
                }
            }
            const resp = {
                statusCode: reply.status || 0,
                statusMessage: reply.statusText || "",
                headers: respHeaders,
                bytes: req.binary ? (body ? body.length : 0) : rawText.length,
                body: body,
                raw: rawText
            };
            cb(null, resp, body);
        }, function (err) {
            if (cancelled || typeof cb !== "function") return;
            cb(err instanceof Error ? err : new Error(String(err)), null, null);
        });

        return function cancel() { cancelled = true; };
    }

    const EVENT_NAMES = {
        request: "request",
        inited: "inited",
        updateAlert: "updateAlert"
    };

    let requestHandler = null;
    let initData = null;
    let initResolve = null;
    let updateAlertData = null;
    let headerInfo = { name: "", description: "", version: "", author: "", homepage: "" };

    const initPromise = new Promise(function (resolve) { initResolve = resolve; });

    const lx = {
        version: "2.0.0",
        env: "mobile",
        EVENT_NAMES: EVENT_NAMES,
        currentScriptInfo: headerInfo,
        request: lxRequest,
        on: function (eventName, handler) {
            if (eventName === EVENT_NAMES.request && typeof handler === "function") {
                requestHandler = handler;
            }
        },
        send: function (eventName, data) {
            if (eventName === EVENT_NAMES.inited) {
                initData = data || {};
                if (initResolve) {
                    const r = initResolve;
                    initResolve = null;
                    r(initData);
                }
            } else if (eventName === EVENT_NAMES.updateAlert && data && !updateAlertData) {
                updateAlertData = {
                    log: String(data.log || "").slice(0, 1024),
                    updateUrl: data.updateUrl ? String(data.updateUrl).slice(0, 1024) : null
                };
            }
            return Promise.resolve();
        },
        utils: {
            buffer: {
                from: function (input, encoding) { return wrapBuf(toBytes(input, encoding)); },
                bufToString: function (buf, format) { return bufToString(buf, format); }
            },
            crypto: {
                md5: function (str) { return callCrypto({ op: "md5", text: String(str || "") }); },
                randomBytes: function (size) { return callCrypto({ op: "randomBytes", size: Number(size) || 0 }); },
                aesEncrypt: function (buffer, mode, key, iv) {
                    return callCrypto({
                        op: "aesEncrypt",
                        dataBase64: bytesToB64(toBytes(buffer)),
                        mode: String(mode || "aes-128-cbc"),
                        keyBase64: bytesToB64(toBytes(key)),
                        ivBase64: bytesToB64(toBytes(iv))
                    });
                },
                rsaEncrypt: function (buffer, key) {
                    return callCrypto({
                        op: "rsaEncrypt",
                        dataBase64: bytesToB64(toBytes(buffer)),
                        key: typeof key === "string" ? key : bufToString(key, "utf8")
                    });
                }
            },
            zlib: {
                inflate: function (buffer) {
                    return Promise.resolve().then(function () {
                        return callCrypto({ op: "inflate", dataBase64: bytesToB64(toBytes(buffer)) });
                    });
                },
                deflate: function (buffer) {
                    return Promise.resolve().then(function () {
                        return callCrypto({ op: "deflate", dataBase64: bytesToB64(toBytes(buffer)) });
                    });
                }
            }
        }
    };

    g.lx = lx;

    function formatInterval(seconds) {
        const s = Math.max(0, Math.round(Number(seconds) || 0));
        if (!s) return "";
        const m = Math.floor(s / 60);
        const r = s % 60;
        return (m < 10 ? "0" : "") + m + ":" + (r < 10 ? "0" : "") + r;
    }

    function stripPlatformPrefix(v, sourceKey) {
        let s = String(v || "").trim();
        if (!s) return "";
        if (sourceKey) {
            const escaped = String(sourceKey).replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
            s = s.replace(new RegExp("^" + escaped + "[_:]", "i"), "");
        }
        return s.replace(/^(qq|tx|tencent|netease|wy|cloudmusic|kugou|kg|kuwo|kw|migu|mg|qishui|qs|soda|bilibili|bili|youtube|yt|baidu|bd|xiami|xm|5sing|maoer)[_:]/i, "");
    }

    function extractNestedSourceData(raw, sourceKey) {
        const srcAliases = {
            tx: ["qq", "tx", "tencent"],
            wy: ["netease", "wy", "cloudmusic"],
            kg: ["kugou", "kg"],
            kw: ["kuwo", "kw"],
            mg: ["migu", "mg"],
            qs: ["qishui", "qs", "soda"],
            bili: ["bilibili", "bili"],
            bd: ["baidu", "bd"],
            xm: ["xiami", "xm"]
        };
        let srcData = {};
        if (raw._src && typeof raw._src === "object") {
            const aliases = srcAliases[sourceKey] || [sourceKey];
            let found = false;
            for (let i = 0; i < aliases.length; i++) {
                const entry = raw._src[aliases[i]];
                if (entry && typeof entry === "object") {
                    srcData = entry;
                    found = true;
                    break;
                }
            }
            if (!found) {
                const keys = Object.keys(raw._src);
                if (keys.length === 1 && raw._src[keys[0]] && typeof raw._src[keys[0]] === "object") {
                    srcData = raw._src[keys[0]];
                }
            }
        }
        const ceruData = raw._ceruRef && raw._ceruRef.data && typeof raw._ceruRef.data === "object"
            ? raw._ceruRef.data
            : {};
        const ceruSong = ceruData.song && typeof ceruData.song === "object" ? ceruData.song : {};
        return Object.assign({}, srcData, ceruData, ceruSong);
    }

    function collectQualityMap(raw, d) {
        const map = {};
        function mergeEntry(type, entry) {
            if (!type) return;
            const t = String(type);
            const cur = map[t] || {};
            if (entry && typeof entry === "object") {
                if (entry.hash && !cur.hash) cur.hash = String(entry.hash);
                if (entry.size && !cur.size) cur.size = String(entry.size);
            }
            map[t] = cur;
        }
        function scanObj(obj) {
            if (!obj || typeof obj !== "object") return;
            Object.keys(obj).forEach(function (k) {
                if (obj[k] && typeof obj[k] === "object") mergeEntry(k, obj[k]);
            });
        }
        function scanArr(arr) {
            if (!Array.isArray(arr)) return;
            arr.forEach(function (item) {
                if (typeof item === "string") mergeEntry(item, {});
                else if (item && typeof item === "object" && item.type) mergeEntry(item.type, item);
            });
        }
        scanObj(raw._types);
        scanObj(raw.meta && raw.meta._qualitys);
        scanObj(d._types);
        scanArr(raw.types);
        scanArr(raw.meta && raw.meta.qualitys);
        scanArr(d.types);

        const h128 = d.hash || d.FileHash || d.fileHash || raw.hash || raw.fileHash || (raw.meta && raw.meta.hash);
        const h320 = d.hash320 || d["320hash"] || d.HQFileHash || d.hash_320 || raw.hash320 || raw["320hash"];
        const hFlac = d.hashSq || d.sqhash || d.SQFileHash || d.hash_flac || raw.hashSq || raw.sqhash;
        const hHigh = d.hashHigh || d.hash_high || d.ResFileHash || raw.hashHigh;
        if (h128) mergeEntry("128k", { hash: stripPlatformPrefix(h128, "kg") });
        if (h320) mergeEntry("320k", { hash: stripPlatformPrefix(h320, "kg") });
        if (hFlac) mergeEntry("flac", { hash: stripPlatformPrefix(hFlac, "kg") });
        if (hHigh) mergeEntry("flac24bit", { hash: stripPlatformPrefix(hHigh, "kg") });
        return map;
    }

    function toLxMusicInfo(song, sourceKey, lxType) {
        const raw = song && typeof song === "object" ? song : {};
        const d = extractNestedSourceData(raw, sourceKey);
        const songmid = stripPlatformPrefix(
            raw.songmid || raw.mid || d.mid || d.songmid || d.rid || d.trackId || d.contentId || d.hash || d.audio_id || d.id || raw.musicId || raw.id || "",
            sourceKey
        );
        const qualityMap = collectQualityMap(raw, d);
        const q = String(lxType || "128k").toLowerCase();
        const fallbackHash = stripPlatformPrefix(
            (qualityMap["128k"] && qualityMap["128k"].hash)
                || raw.hash || raw.fileHash || d.hash || d.FileHash || (raw.meta && raw.meta.hash) || songmid,
            sourceKey
        );
        const preferredHash = (qualityMap[q] && qualityMap[q].hash)
            || ((q === "flac24bit" || q === "hires" || q === "master")
                ? ((qualityMap["flac24bit"] && qualityMap["flac24bit"].hash) || (qualityMap["flac"] && qualityMap["flac"].hash) || (qualityMap["320k"] && qualityMap["320k"].hash))
                : (q === "flac"
                    ? ((qualityMap["flac"] && qualityMap["flac"].hash) || (qualityMap["320k"] && qualityMap["320k"].hash))
                    : (q === "320k" ? (qualityMap["320k"] && qualityMap["320k"].hash) : null)))
            || fallbackHash;
        const hash = stripPlatformPrefix(preferredHash, sourceKey);

        if (q && !qualityMap[q]) {
            qualityMap[q] = hash ? { hash: hash } : {};
        } else if (q && qualityMap[q] && !qualityMap[q].hash && hash) {
            qualityMap[q].hash = hash;
        }
        ["128k", "320k", "flac"].forEach(function (tier) {
            if (!qualityMap[tier] && hash) qualityMap[tier] = { hash: hash };
        });

        const typesArr = Object.keys(qualityMap).map(function (t) {
            const entry = qualityMap[t] || {};
            const out = { type: t, size: entry.size || null };
            if (entry.hash) out.hash = entry.hash;
            return out;
        });

        const mediaMid = String(raw.strMediaMid || d.strMediaMid || d.mediaMid || songmid);
        const rid = stripPlatformPrefix(raw.rid || d.rid || songmid, sourceKey);
        const trackId = stripPlatformPrefix(raw.trackId || d.trackId || songmid, sourceKey);
        const contentId = String(raw.contentId || d.contentId || "");
        const copyrightId = String(raw.copyrightId || d.copyrightId || songmid);
        const songId = contentId || String(d.songId || songmid);
        const title = String(raw.title || raw.name || "");
        const singer = String(raw.artist || raw.singer || "");
        const albumName = String(raw.album || raw.albumName || "");
        const albumId = String(raw.albumId || raw.albumid || raw.albummid || d.albumId || d.album_id || "");
        const albumAudioId = String(raw.albumAudioId || d.albumAudioId || d.album_audio_id || d.MixSongID || "");
        const duration = Number(raw.duration || 0);
        const interval = raw.interval ? String(raw.interval) : formatInterval(duration);

        const meta = Object.assign({
            songId: songId,
            albumName: albumName,
            albumId: albumId,
            picUrl: raw.artwork || raw.picUrl || raw.img || "",
            hash: hash,
            strMediaMid: mediaMid,
            copyrightId: copyrightId,
            albumAudioId: albumAudioId || undefined,
            qualitys: typesArr,
            _qualitys: qualityMap
        }, raw.meta || {});
        if (!meta._qualitys || !Object.keys(meta._qualitys).length) meta._qualitys = qualityMap;
        if (!Array.isArray(meta.qualitys) || !meta.qualitys.length) meta.qualitys = typesArr;
        if (!meta.hash && hash) meta.hash = hash;
        if (!meta.albumId && albumId) meta.albumId = albumId;
        if (!meta.albumAudioId && albumAudioId) meta.albumAudioId = albumAudioId;
        if (!meta.strMediaMid && mediaMid) meta.strMediaMid = mediaMid;
        if (!meta.copyrightId && copyrightId) meta.copyrightId = copyrightId;

        return Object.assign({}, raw, {
            id: songmid,
            songmid: songmid,
            mid: songmid,
            rid: rid,
            trackId: trackId,
            strMediaMid: mediaMid,
            hash: hash,
            contentId: contentId,
            copyrightId: copyrightId,
            songId: songId,
            name: title,
            singer: singer,
            albumName: albumName,
            albumId: albumId,
            albumAudioId: albumAudioId || undefined,
            interval: interval,
            source: sourceKey,
            types: typesArr,
            _types: qualityMap,
            meta: meta
        });
    }

    function mapQuality(requested, supportedList) {
        const avail = Array.isArray(supportedList) && supportedList.length
            ? supportedList.map(function (q) { return String(q); })
            : ["128k", "320k", "flac"];
        const req = String(requested || "standard").toLowerCase();
        // Direct match first (e.g. '320k', 'flac', 'flac24bit', 'hires')
        if (avail.indexOf(req) >= 0) return req;
        const tiers = {
            low: ["128k", "192k", "320k", "flac"],
            standard: ["128k", "192k", "320k", "flac"],
            high: ["320k", "192k", "flac", "128k"],
            super: ["flac", "flac24bit", "hires", "320k", "128k"],
            master: ["master", "hires", "flac24bit", "atmos_plus", "atmos", "flac", "320k", "128k"]
        };
        const order = tiers[req] || tiers.standard;
        for (let i = 0; i < order.length; i++) {
            if (avail.indexOf(order[i]) >= 0) return order[i];
        }
        return avail[0];
    }

    function declaredSourcesMap() {
        const out = {};
        const sources = initData && initData.sources && typeof initData.sources === "object" ? initData.sources : {};
        Object.keys(sources).forEach(function (key) {
            const entry = sources[key];
            if (!entry || typeof entry !== "object") return;
            const actions = Array.isArray(entry.actions) ? entry.actions : [];
            const qualitys = Array.isArray(entry.qualitys) ? entry.qualitys.map(String) : ["128k", "320k", "flac"];
            out[key] = {
                name: String(entry.name || key),
                actions: actions.map(String),
                qualitys: qualitys
            };
        });
        return out;
    }

    function pickSearchableSource() {
        const map = declaredSourcesMap();
        const keys = Object.keys(map);
        for (let i = 0; i < keys.length; i++) {
            if (map[keys[i]].actions.indexOf("search") >= 0) return keys[i];
        }
        return null;
    }

    g.__mfLoad = async function () {
        const code = g.__mfSource();
        headerInfo = parseHeader(code);
        headerInfo.rawScript = code;
        lx.currentScriptInfo = headerInfo;
        const result = {
            error: null,
            protocol: "lx",
            role: "resolver"
        };
        try {
            // Execute LX script in global scope where globalThis.lx is visible.
            Function("'use strict';\n" + code + "\n")();
            // Wait up to 8s for async inited event (many LX scripts call send(inited) synchronously or in microtask).
            const waited = await Promise.race([
                initPromise,
                g.__mfDelay(8000).then(function () { return null; })
            ]);
            if (!waited || !waited.sources || !Object.keys(waited.sources).length) {
                result.error = "cannot_parse";
                result.message = "LX script did not emit inited sources";
            }
        } catch (e) {
            result.error = "cannot_parse";
            result.message = String(e && e.message || e);
        }

        const sourcesMap = declaredSourcesMap();
        const sourceKeys = Object.keys(sourcesMap);
        const methods = [];
        if (sourceKeys.some(function (k) { return sourcesMap[k].actions.indexOf("musicUrl") >= 0; })) {
            methods.push("getMediaSource");
        }
        if (sourceKeys.some(function (k) { return sourcesMap[k].actions.indexOf("lyric") >= 0; })) {
            methods.push("getLyric");
        }
        if (sourceKeys.some(function (k) { return sourcesMap[k].actions.indexOf("pic") >= 0; })) {
            methods.push("getMusicInfo");
        }
        if (pickSearchableSource()) {
            methods.push("search");
        }

        const displayName = headerInfo.name || "LX Source";
        result.displayName = displayName;
        result.platform = result.error ? null : ("lx:" + displayName);
        result.version = headerInfo.version || null;
        result.author = headerInfo.author || null;
        result.description = headerInfo.description || null;
        result.homepage = headerInfo.homepage || null;
        result.methods = methods;
        result.resolverSources = {};
        result.providerNames = {};
        sourceKeys.forEach(function (k) {
            result.resolverSources[k] = sourcesMap[k].qualitys;
            if (sourcesMap[k].name) result.providerNames[k] = sourcesMap[k].name;
        });
        if (updateAlertData) result.updateAlert = updateAlertData;
        return JSON.stringify(result);
    };

    g.__mfCall = async function (method, argsJson) {
        if (!requestHandler) return JSON.stringify({ missing: true });
        const args = JSON.parse(argsJson || "[]");
        const sourcesMap = declaredSourcesMap();

        if (method === "getMediaSource") {
            const song = args[0] || {};
            const quality = args[1] || "standard";
            const explicitSource = args[2] ? String(args[2]) : (song._lxSource ? String(song._lxSource) : null);
            const sourceKey = explicitSource && sourcesMap[explicitSource]
                ? explicitSource
                : (song.source && sourcesMap[song.source] ? String(song.source) : Object.keys(sourcesMap)[0]);
            if (!sourceKey || !sourcesMap[sourceKey]) return JSON.stringify({ value: null });
            const lxType = mapQuality(quality, sourcesMap[sourceKey].qualitys);
            const musicInfo = toLxMusicInfo(song, sourceKey, lxType);
            const reply = await requestHandler({
                source: sourceKey,
                action: "musicUrl",
                info: { type: lxType, musicInfo: musicInfo }
            });
            if (!reply) return JSON.stringify({ value: null });
            if (typeof reply === "string") {
                return JSON.stringify({ value: { url: reply, quality: lxType } });
            }
            if (typeof reply === "object" && reply.url) {
                return JSON.stringify({ value: { url: String(reply.url), headers: reply.headers || {}, quality: lxType } });
            }
            return JSON.stringify({ value: null });
        }

        if (method === "getLyric") {
            const song = args[0] || {};
            const sourceKey = (args[1] && sourcesMap[args[1]] ? String(args[1]) : null)
                || (song._lxSource && sourcesMap[song._lxSource] ? String(song._lxSource) : null)
                || Object.keys(sourcesMap).find(function (k) { return sourcesMap[k].actions.indexOf("lyric") >= 0; });
            if (!sourceKey) return JSON.stringify({ missing: true });
            const reply = await requestHandler({
                source: sourceKey,
                action: "lyric",
                info: { musicInfo: toLxMusicInfo(song, sourceKey) }
            });
            if (!reply) return JSON.stringify({ value: null });
            if (typeof reply === "string") return JSON.stringify({ value: { rawLrc: reply } });
            return JSON.stringify({
                value: {
                    rawLrc: reply.lyric || reply.rawLrc || null,
                    translation: reply.tlyric || reply.translation || null
                }
            });
        }

        if (method === "getMusicInfo") {
            const song = args[0] || {};
            const sourceKey = (args[1] && sourcesMap[args[1]] ? String(args[1]) : null)
                || (song._lxSource && sourcesMap[song._lxSource] ? String(song._lxSource) : null)
                || Object.keys(sourcesMap).find(function (k) { return sourcesMap[k].actions.indexOf("pic") >= 0; });
            if (!sourceKey || sourcesMap[sourceKey].actions.indexOf("pic") < 0) return JSON.stringify({ missing: true });
            const reply = await requestHandler({
                source: sourceKey,
                action: "pic",
                info: { musicInfo: toLxMusicInfo(song, sourceKey) }
            });
            if (typeof reply === "string" && reply.trim()) {
                return JSON.stringify({ value: { artwork: reply.trim() } });
            }
            if (reply && typeof reply === "object" && typeof reply.url === "string" && reply.url.trim()) {
                return JSON.stringify({ value: { artwork: reply.url.trim() } });
            }
            return JSON.stringify({ value: null });
        }

        if (method === "search") {
            const sourceKey = pickSearchableSource();
            if (!sourceKey) return JSON.stringify({ missing: true });
            const query = String(args[0] || "");
            const page = Number(args[1] || 1);
            const reply = await requestHandler({
                source: sourceKey,
                action: "search",
                info: { keyword: query, query: query, page: page, limit: 30 }
            });
            const list = Array.isArray(reply) ? reply : (reply && (reply.list || reply.items || reply.data)) || [];
            const items = list.map(function (it) {
                return Object.assign({}, it, {
                    id: String(it.songmid || it.id || ""),
                    title: String(it.name || it.title || ""),
                    artist: String(it.singer || it.artist || ""),
                    album: String(it.albumName || it.album || ""),
                    artwork: String(it.img || it.picUrl || it.artwork || ""),
                    _lxSource: sourceKey
                });
            });
            return JSON.stringify({ value: { isEnd: items.length < 20, data: items } });
        }

        return JSON.stringify({ missing: true });
    };
})();
