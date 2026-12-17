package com.vineyard.editoraPRO.app.domain.engine

/**
 * Pure JavaScript Canvas2D proxy, ImageData/Gradient wrappers, OfflineAudioContext shim,
 * and `runtime` object bindings executed inside QuickJS.
 * All media, canvas, shader, vision, and audio APIs are 100% dynamic and resolve on the fly.
 */
object JsRuntimeBootstrap {

    val SCRIPT: String = """
        (function() {
          function _prop(obj, key) {
            if (obj === null || obj === undefined) return undefined;
            if (typeof Map !== "undefined" && obj instanceof Map) {
              return obj.get(key);
            }
            return obj[key];
          }

          function _mapToPlain(obj) {
            if (!obj) return obj;
            if (typeof Map !== "undefined" && obj instanceof Map) {
              const out = {};
              obj.forEach(function(v, k) {
                out[k] = v;
              });
              return out;
            }
            return obj;
          }

          function _toHandle(obj) {
            if (obj === null || obj === undefined || obj === "" || obj === false) return "";
            if (typeof obj === "string") return obj;
            if (obj.__handle) return obj.__handle;
            if (obj.canvas && obj.canvas.__handle) return obj.canvas.__handle;
            if (typeof obj.clipIndex === "number") return "__clip_" + obj.clipIndex;
            if (typeof obj === "number") return isNaN(obj) ? "" : ("__clip_" + Math.floor(obj));
            return "";
          }

          function _toFloat32(raw) {
            if (!raw) return new Float32Array(0);
            if (raw instanceof ArrayBuffer || (!raw.buffer && typeof raw.byteLength === "number")) {
              const alignedLen = raw.byteLength - (raw.byteLength % 4);
              return alignedLen > 0
                ? (alignedLen === raw.byteLength ? new Float32Array(raw) : new Float32Array(raw.slice(0, alignedLen)))
                : new Float32Array(0);
            }
            if (raw.buffer) {
              const off = raw.byteOffset || 0;
              const len = raw.byteLength || 0;
              const alignedLen = len - (len % 4);
              if (alignedLen <= 0) return new Float32Array(0);
              if (off % 4 === 0) return new Float32Array(raw.buffer, off, (alignedLen / 4) | 0);
              return new Float32Array(raw.buffer.slice(off, off + alignedLen));
            }
            if (Array.isArray(raw) || typeof raw.length === "number") {
              return new Float32Array(raw);
            }
            return new Float32Array(0);
          }

          function _toUint8Clamped(raw, fallbackLen) {
            if (!raw) return new Uint8ClampedArray(fallbackLen);
            if (raw instanceof ArrayBuffer || (!raw.buffer && typeof raw.byteLength === "number")) {
              return new Uint8ClampedArray(raw, 0, raw.byteLength || fallbackLen);
            }
            if (raw.buffer) {
              return new Uint8ClampedArray(raw.buffer, raw.byteOffset || 0, raw.byteLength || fallbackLen);
            }
            if (Array.isArray(raw) || typeof raw.length === "number") {
              return new Uint8ClampedArray(raw);
            }
            return new Uint8ClampedArray(fallbackLen);
          }

          function _toInt8(raw) {
            if (!raw) return new Int8Array(0);
            if (raw instanceof ArrayBuffer || (!raw.buffer && typeof raw.byteLength === "number")) {
              return new Int8Array(raw);
            }
            if (raw.buffer) {
              return new Int8Array(raw.buffer, raw.byteOffset || 0, raw.byteLength || raw.length || 0);
            }
            if (Array.isArray(raw) || typeof raw.length === "number") {
              return new Int8Array(raw);
            }
            return new Int8Array(0);
          }

          function _extractInterleavedBytes(buf) {
            if (!buf) return null;
            if (buf._rawInterleaved && buf._rawInterleaved.length > 0) {
              return {
                bytes: _toInt8(buf._rawInterleaved),
                sampleRate: (Number(buf.sampleRate) || 44100) | 0,
                channels: Math.max(1, Number(buf.numberOfChannels) || 1) | 0
              };
            }
            if (buf._channels && buf._channels.length > 0) {
              const chCount = buf._channels.length;
              if (chCount === 1) {
                return {
                  bytes: _toInt8(buf._channels[0]),
                  sampleRate: (Number(buf.sampleRate) || 44100) | 0,
                  channels: 1
                };
              }
              const frames = buf._channels[0].length | 0;
              const interleaved = new Float32Array(frames * chCount);
              for (let i = 0; i < frames; i++) {
                for (let c = 0; c < chCount; c++) {
                  interleaved[i * chCount + c] = buf._channels[c][i] || 0;
                }
              }
              return {
                bytes: _toInt8(interleaved),
                sampleRate: (Number(buf.sampleRate) || 44100) | 0,
                channels: chCount
              };
            }
            if (typeof buf.getChannelData === "function") {
              const chCount = Math.max(1, Number(buf.numberOfChannels) || 1) | 0;
              const c0 = buf.getChannelData(0);
              if (!c0 || c0.length <= 0) return null;
              if (chCount === 1) {
                return {
                  bytes: _toInt8(c0),
                  sampleRate: (Number(buf.sampleRate) || 44100) | 0,
                  channels: 1
                };
              }
              const channelsArr = [];
              for (let c = 0; c < chCount; c++) {
                channelsArr.push(buf.getChannelData(c) || c0);
              }
              const frames = c0.length | 0;
              const interleaved = new Float32Array(frames * chCount);
              for (let i = 0; i < frames; i++) {
                for (let c = 0; c < chCount; c++) {
                  interleaved[i * chCount + c] = channelsArr[c][i] || 0;
                }
              }
              return {
                bytes: _toInt8(interleaved),
                sampleRate: (Number(buf.sampleRate) || 44100) | 0,
                channels: chCount
              };
            }
            return null;
          }

          function _resolveAudioSourceTag(src) {
            if (src === null || src === undefined) return "";
            if (typeof src === "string") {
              const low = src.trim().toLowerCase();
              if (low === "ref" || low === "reference") return "ref";
              if (low === "custom" || low === "music") return "custom";
              if (low.startsWith("clip:")) return low;
              if (low.startsWith("__clip_")) return "clip:" + low.slice(7);
              const numVal = Number(low);
              if (low !== "" && Number.isFinite(numVal)) return "clip:" + Math.floor(numVal);
              return low;
            }
            if (typeof src === "number" && Number.isFinite(src)) {
              return "clip:" + Math.floor(src);
            }
            if (typeof src === "object") {
              if (src.__directSourceTag) return String(src.__directSourceTag);
              if (src.__audioSourceTag) return String(src.__audioSourceTag);
              if (typeof src.__audioClipIdx === "number") return "clip:" + Math.floor(src.__audioClipIdx);
              if (typeof src.clipIndex === "number") return "clip:" + Math.floor(src.clipIndex);
              if (src.__handle && String(src.__handle).startsWith("__clip_")) {
                return "clip:" + String(src.__handle).slice(7);
              }
            }
            return "";
          }

          function _makeGradient(id) {
            return {
              __gradId: id,
              addColorStop: function(offset, color) {
                __host.gradAddStop(id, Number(offset) || 0, String(color || "#000"));
              }
            };
          }

          function _makeAudioBuffer(res) {
            if (!res) return null;
            const sr = Number(_prop(res, "sampleRate")) || 44100;
            const ch = Math.max(1, Number(_prop(res, "channels")) || 1);
            const dur = Number(_prop(res, "duration")) || 0;
            const rawClipIdx = _prop(res, "__audioClipIdx");
            const sourceTag = _prop(res, "__audioSourceTag");
            const rawBytes = _prop(res, "bytes") || _prop(res, "samples") || null;
            const rawFloats = _toFloat32(rawBytes);
            const totalFrames = ch > 0 ? ((rawFloats.length / ch) | 0) : rawFloats.length;

            let ch0;
            const channelsList = [];
            if (ch === 1) {
              // Zero-copy view for mono audio prevents doubling memory usage on long tracks
              ch0 = rawFloats;
              channelsList.push(ch0);
            } else {
              ch0 = new Float32Array(totalFrames);
              const ch1 = new Float32Array(totalFrames);
              for (let i = 0; i < totalFrames; i++) {
                ch0[i] = rawFloats[i * ch] || 0;
                ch1[i] = rawFloats[i * ch + 1] || 0;
              }
              channelsList.push(ch0);
              channelsList.push(ch1);
            }

            return {
              __isAudioBuffer: true,
              __audioClipIdx: typeof rawClipIdx === "number" ? rawClipIdx : undefined,
              __audioSourceTag: sourceTag ? String(sourceTag) : undefined,
              sampleRate: sr,
              numberOfChannels: ch,
              length: totalFrames,
              duration: dur > 0 ? dur : (totalFrames / Math.max(1, sr)),
              _channels: channelsList,
              _rawInterleaved: rawFloats,
              getChannelData: function(c) {
                return channelsList[c | 0] || ch0;
              },
              slice: function(startSec, endSec) {
                const sT = Math.max(0, Number(startSec) || 0);
                const maxDur = dur > 0 ? dur : (totalFrames / Math.max(1, sr));
                const eT = Math.max(sT, endSec !== undefined ? Number(endSec) : maxDur);
                const sIdx = Math.min(totalFrames, Math.floor(sT * sr));
                const eIdx = Math.min(totalFrames, Math.ceil(eT * sr));
                const subFrames = Math.max(0, eIdx - sIdx);
                const subFloats = new Float32Array(subFrames * ch);
                subFloats.set(rawFloats.subarray(sIdx * ch, eIdx * ch));
                const sliced = _makeAudioBuffer({
                  sampleRate: sr,
                  channels: ch,
                  duration: subFrames / Math.max(1, sr),
                  bytes: subFloats.buffer
                });
                if (sliced && sourceTag) {
                  sliced.__directSourceTag = String(sourceTag);
                  sliced.__directStartSec = sT;
                  sliced.__directEndSec = eT;
                }
                return sliced;
              }
            };
          }

          function _makeCtx(handle) {
            const state = {
              fillStyle: "#000000",
              strokeStyle: "#000000",
              lineWidth: 1,
              lineCap: "butt",
              lineJoin: "miter",
              miterLimit: 10,
              globalAlpha: 1,
              globalCompositeOperation: "source-over",
              font: "16px sans-serif",
              textAlign: "left",
              textBaseline: "alphabetic",
              shadowColor: "transparent",
              shadowBlur: 0,
              shadowOffsetX: 0,
              shadowOffsetY: 0,
              lineDashOffset: 0,
              _lineDash: []
            };

            const canvasRef = {
              __handle: handle,
              get width() { return __host.getWidth(handle); },
              set width(v) { __host.ensureCanvas(handle, Math.max(2, v | 0), this.height); },
              get height() { return __host.getHeight(handle); },
              set height(v) { __host.ensureCanvas(handle, this.width, Math.max(2, v | 0)); },
              getContext: function() { return ctx; }
            };

            const ctx = {
              canvas: canvasRef,
              get fillStyle() { return state.fillStyle; },
              set fillStyle(v) {
                state.fillStyle = v;
                if (v && v.__gradId) __host.setFillStyle(handle, String(v.__gradId));
                else __host.setFillStyle(handle, String(v ?? "#000000"));
              },
              get strokeStyle() { return state.strokeStyle; },
              set strokeStyle(v) {
                state.strokeStyle = v;
                if (v && v.__gradId) __host.setStrokeStyle(handle, String(v.__gradId));
                else __host.setStrokeStyle(handle, String(v ?? "#000000"));
              },
              get lineWidth() { return state.lineWidth; },
              set lineWidth(v) {
                state.lineWidth = Number(v) || 1;
                __host.setNumProp(handle, "lineWidth", state.lineWidth);
              },
              get lineCap() { return state.lineCap; },
              set lineCap(v) { state.lineCap = String(v || "butt"); __host.setStrProp(handle, "lineCap", state.lineCap); },
              get lineJoin() { return state.lineJoin; },
              set lineJoin(v) { state.lineJoin = String(v || "miter"); __host.setStrProp(handle, "lineJoin", state.lineJoin); },
              get miterLimit() { return state.miterLimit; },
              set miterLimit(v) { state.miterLimit = Number(v) || 10; __host.setNumProp(handle, "miterLimit", state.miterLimit); },
              get globalAlpha() { return state.globalAlpha; },
              set globalAlpha(v) {
                const a = Number(v);
                state.globalAlpha = Number.isFinite(a) ? Math.max(0, Math.min(1, a)) : 1;
                __host.setNumProp(handle, "globalAlpha", state.globalAlpha);
              },
              get globalCompositeOperation() { return state.globalCompositeOperation; },
              set globalCompositeOperation(v) {
                state.globalCompositeOperation = String(v || "source-over");
                __host.setStrProp(handle, "compositeOp", state.globalCompositeOperation);
              },
              get font() { return state.font; },
              set font(v) { state.font = String(v || "16px sans-serif"); __host.setStrProp(handle, "font", state.font); },
              get textAlign() { return state.textAlign; },
              set textAlign(v) { state.textAlign = String(v || "left"); __host.setStrProp(handle, "textAlign", state.textAlign); },
              get textBaseline() { return state.textBaseline; },
              set textBaseline(v) { state.textBaseline = String(v || "alphabetic"); __host.setStrProp(handle, "textBaseline", state.textBaseline); },
              get shadowColor() { return state.shadowColor; },
              set shadowColor(v) { state.shadowColor = String(v || "transparent"); __host.setStrProp(handle, "shadowColor", state.shadowColor); },
              get shadowBlur() { return state.shadowBlur; },
              set shadowBlur(v) { state.shadowBlur = Number(v) || 0; __host.setNumProp(handle, "shadowBlur", state.shadowBlur); },
              get shadowOffsetX() { return state.shadowOffsetX; },
              set shadowOffsetX(v) { state.shadowOffsetX = Number(v) || 0; __host.setNumProp(handle, "shadowOffsetX", state.shadowOffsetX); },
              get shadowOffsetY() { return state.shadowOffsetY; },
              set shadowOffsetY(v) { state.shadowOffsetY = Number(v) || 0; __host.setNumProp(handle, "shadowOffsetY", state.shadowOffsetY); },
              get lineDashOffset() { return state.lineDashOffset; },
              set lineDashOffset(v) { state.lineDashOffset = Number(v) || 0; __host.setNumProp(handle, "lineDashOffset", state.lineDashOffset); },
              set filter(v) {},
              get filter() { return "none"; },
              set imageSmoothingEnabled(v) {},
              get imageSmoothingEnabled() { return true; },
              set imageSmoothingQuality(v) {},
              get imageSmoothingQuality() { return "high"; },

              save: function() { __host.save(handle); },
              restore: function() { __host.restore(handle); },
              translate: function(x, y) { __host.translate(handle, Number(x) || 0, Number(y) || 0); },
              rotate: function(rad) { __host.rotate(handle, Number(rad) || 0); },
              scale: function(sx, sy) { __host.scale(handle, Number(sx) || 1, Number(sy) || 1); },
              transform: function(a, b, c, d, e, f) { __host.transform(handle, +a||1, +b||0, +c||0, +d||1, +e||0, +f||0); },
              setTransform: function(a, b, c, d, e, f) {
                if (typeof a === "object" && a) {
                  __host.setTransform(handle, +a.a||1, +a.b||0, +a.c||0, +a.d||1, +a.e||0, +a.f||0);
                } else {
                  __host.setTransform(handle, +a||1, +b||0, +c||0, +d||1, +e||0, +f||0);
                }
              },
              resetTransform: function() { __host.setTransform(handle, 1, 0, 0, 1, 0, 0); },

              setLineDash: function(arr) {
                const list = Array.isArray(arr) ? arr.map(Number) : [];
                state._lineDash = list;
                __host.setLineDash(handle, list);
              },
              getLineDash: function() { return state._lineDash.slice(); },

              clearRect: function(x, y, w, h) { __host.clearRect(handle, +x||0, +y||0, +w||0, +h||0); },
              fillRect: function(x, y, w, h) { __host.fillRect(handle, +x||0, +y||0, +w||0, +h||0); },
              strokeRect: function(x, y, w, h) { __host.strokeRect(handle, +x||0, +y||0, +w||0, +h||0); },

              beginPath: function() { __host.beginPath(handle); },
              closePath: function() { __host.closePath(handle); },
              moveTo: function(x, y) { __host.moveTo(handle, +x||0, +y||0); },
              lineTo: function(x, y) { __host.lineTo(handle, +x||0, +y||0); },
              quadraticCurveTo: function(cpx, cpy, x, y) { __host.quadraticCurveTo(handle, +cpx||0, +cpy||0, +x||0, +y||0); },
              bezierCurveTo: function(c1x, c1y, c2x, c2y, x, y) { __host.bezierCurveTo(handle, +c1x||0, +c1y||0, +c2x||0, +c2y||0, +x||0, +y||0); },
              rect: function(x, y, w, h) { __host.rect(handle, +x||0, +y||0, +w||0, +h||0); },
              roundRect: function(x, y, w, h, r) {
                const rr = Array.isArray(r) ? (+r[0] || 0) : (+r || 0);
                __host.roundRect(handle, +x||0, +y||0, +w||0, +h||0, rr);
              },
              arc: function(x, y, r, s, e, ccw) { __host.arc(handle, +x||0, +y||0, +r||0, +s||0, +e||0, !!ccw); },
              ellipse: function(x, y, rx, ry, rot, s, e, ccw) {
                __host.ellipse(handle, +x||0, +y||0, +rx||0, +ry||0, +rot||0, +s||0, +e||0, !!ccw);
              },
              fill: function(rule) { __host.fill(handle, typeof rule === "string" ? rule : "nonzero"); },
              stroke: function() { __host.stroke(handle); },
              clip: function() { __host.clip(handle); },

              fillText: function(txt, x, y, maxW) {
                __host.fillText(handle, String(txt ?? ""), +x||0, +y||0, maxW !== undefined ? (+maxW || 0) : -1);
              },
              strokeText: function(txt, x, y, maxW) {
                __host.strokeText(handle, String(txt ?? ""), +x||0, +y||0, maxW !== undefined ? (+maxW || 0) : -1);
              },
              measureText: function(txt) {
                return { width: __host.measureText(handle, String(txt ?? "")) };
              },

              createLinearGradient: function(x0, y0, x1, y1) {
                return _makeGradient(__host.gradLinear(+x0||0, +y0||0, +x1||0, +y1||0));
              },
              createRadialGradient: function(x0, y0, r0, x1, y1, r1) {
                return _makeGradient(__host.gradRadial(+x0||0, +y0||0, +r0||0, +x1||0, +y1||0, +r1||0));
              },

              drawImage: function(src, a1, a2, a3, a4, a5, a6, a7, a8) {
                const srcHandle = _toHandle(src);
                if (!srcHandle) return;
                if (arguments.length >= 9) {
                  __host.drawImage(handle, srcHandle, +a1||0, +a2||0, +a3||0, +a4||0, +a5||0, +a6||0, +a7||0, +a8||0);
                } else if (arguments.length >= 5) {
                  __host.drawImage(handle, srcHandle, 0, 0, -1, -1, +a1||0, +a2||0, +a3||0, +a4||0);
                } else {
                  __host.drawImage(handle, srcHandle, 0, 0, -1, -1, +a1||0, +a2||0, -1, -1);
                }
              },

              createImageData: function(w, h) {
                const iw = Math.max(1, (typeof w === "object" ? w.width : w) | 0);
                const ih = Math.max(1, (typeof w === "object" ? w.height : h) | 0);
                return { width: iw, height: ih, data: new Uint8ClampedArray(iw * ih * 4) };
              },
              getImageData: function(x, y, w, h) {
                const iw = Math.max(1, w | 0);
                const ih = Math.max(1, h | 0);
                const raw = __host.getImageData(handle, x | 0, y | 0, iw, ih);
                const data = _toUint8Clamped(raw, iw * ih * 4);
                return { width: iw, height: ih, data: data };
              },
              putImageData: function(imgData, dx, dy) {
                if (!imgData || !imgData.data) return;
                const u8 = _toInt8(imgData.data);
                __host.putImageData(handle, u8, dx | 0, dy | 0, imgData.width | 0, imgData.height | 0);
              }
            };
            return ctx;
          }

          function _wrapCanvasHandle(handle) {
            if (!handle) return null;
            let cachedCtx = null;
            return {
              __handle: handle,
              get width() { return __host.getWidth(handle); },
              set width(v) { __host.ensureCanvas(handle, Math.max(2, v | 0), this.height); },
              get height() { return __host.getHeight(handle); },
              set height(v) { __host.ensureCanvas(handle, this.width, Math.max(2, v | 0)); },
              getContext: function(type) {
                if (!cachedCtx) cachedCtx = _makeCtx(handle);
                return cachedCtx;
              }
            };
          }

          globalThis.__makeCtx = _makeCtx;
          globalThis.__wrapCanvas = _wrapCanvasHandle;
          globalThis.__pendingAudioPromises = [];

          globalThis.runtime = {
            get refInfo() {
              if (globalThis.__refInfo && typeof globalThis.__refInfo === "object") {
                return globalThis.__refInfo;
              }
              return {
                loaded: false,
                hasAudio: false,
                duration: 0,
                audioDuration: 0,
                width: 0,
                height: 0,
                beats: [],
                sceneCuts: []
              };
            },
            get customAudioInfo() {
              if (globalThis.__customAudioInfo && typeof globalThis.__customAudioInfo === "object") {
                return globalThis.__customAudioInfo;
              }
              return {
                loaded: false,
                name: "",
                duration: 0,
                beats: []
              };
            },
            setDuration: function(durationSec) {
              const d = Number(durationSec);
              if (Number.isFinite(d) && d > 0.1) {
                __host.setDuration(d);
              }
            },
            setAudioTimeline: async function(segments) {
              const list = Array.isArray(segments) ? segments : [];
              const normalized = [];
              for (let i = 0; i < list.length; i++) {
                const seg = list[i];
                if (!seg || typeof seg !== "object") continue;
                const rawSource = seg.source !== undefined ? seg.source : (seg.clip !== undefined ? seg.clip : seg.src);
                let sourceTag = _resolveAudioSourceTag(rawSource);
                let rawIn = seg.inSec !== undefined ? seg.inSec : (seg.startSec !== undefined ? seg.startSec : (seg.srcStartSec !== undefined ? seg.srcStartSec : (seg.fromSec !== undefined ? seg.fromSec : 0)));
                let rawOut = seg.outSec !== undefined ? seg.outSec : (seg.endSec !== undefined ? seg.endSec : (seg.srcEndSec !== undefined ? seg.srcEndSec : (seg.toSec !== undefined ? seg.toSec : -1)));
                const inSec = Number.isFinite(Number(rawIn)) ? Math.max(0, Number(rawIn)) : 0;
                let outSec = (rawOut !== undefined && rawOut !== null && Number.isFinite(Number(rawOut))) ? Number(rawOut) : -1;
                if (outSec < 0 && seg.duration !== undefined && Number.isFinite(Number(seg.duration)) && Number(seg.duration) > 0) {
                  outSec = inSec + Number(seg.duration);
                }
                const rawAt = seg.atSec !== undefined ? seg.atSec : (seg.timelineStartSec !== undefined ? seg.timelineStartSec : (seg.offsetSec !== undefined ? seg.offsetSec : (seg.startTime !== undefined ? seg.startTime : 0)));
                const atSec = Number.isFinite(Number(rawAt)) ? Math.max(0, Number(rawAt)) : 0;
                const rawGain = seg.gain !== undefined ? seg.gain : (seg.volume !== undefined ? seg.volume : 1);
                const gain = Number.isFinite(Number(rawGain)) ? Math.max(0, Math.min(4, Number(rawGain))) : 1;
                const rawFadeIn = seg.fadeInSec !== undefined ? seg.fadeInSec : (seg.fadeIn !== undefined ? seg.fadeIn : 0);
                const fadeInSec = Number.isFinite(Number(rawFadeIn)) ? Math.max(0, Number(rawFadeIn)) : 0;
                const rawFadeOut = seg.fadeOutSec !== undefined ? seg.fadeOutSec : (seg.fadeOut !== undefined ? seg.fadeOut : 0);
                const fadeOutSec = Number.isFinite(Number(rawFadeOut)) ? Math.max(0, Number(rawFadeOut)) : 0;
                const rawSpeed = seg.speed !== undefined ? seg.speed : (seg.rate !== undefined ? seg.rate : (seg.playbackRate !== undefined ? seg.playbackRate : 1));
                const speed = (Number.isFinite(Number(rawSpeed)) && Number(rawSpeed) > 0) ? Math.max(0.25, Math.min(4, Number(rawSpeed))) : 1;

                let payload = {
                  sourceTag: sourceTag,
                  inSec: inSec,
                  outSec: outSec,
                  atSec: atSec,
                  gain: gain,
                  fadeInSec: fadeInSec,
                  fadeOutSec: fadeOutSec,
                  speed: speed
                };

                if (rawSource && typeof rawSource === "object" && !rawSource.__directSourceTag) {
                  const isClipObj = (typeof rawSource.clipIndex === "number") || (rawSource.__handle && String(rawSource.__handle).startsWith("__clip_"));
                  if (!isClipObj) {
                    const extracted = _extractInterleavedBytes(rawSource);
                    if (extracted && extracted.bytes.length > 0) {
                      payload.sourceTag = "buffer";
                      payload.bytes = extracted.bytes;
                      payload.sampleRate = extracted.sampleRate;
                      payload.channels = extracted.channels;
                    }
                  }
                }

                if (payload.sourceTag) {
                  normalized.push(payload);
                }
              }

              const p = __hostAsync.setAudioTimeline(normalized);
              globalThis.__pendingAudioPromises.push(p);
              try {
                await p;
              } finally {
                const idx = globalThis.__pendingAudioPromises.indexOf(p);
                if (idx >= 0) globalThis.__pendingAudioPromises.splice(idx, 1);
              }
            },
            getCanvas: function(key, w, h) {
              const handle = __host.getCanvas(String(key || "offscreen"), Math.max(2, w | 0), Math.max(2, h | 0));
              return _wrapCanvasHandle(handle);
            },
            seekClip: async function(media, timeSec) {
              const h = await __hostAsync.seekClip(_toHandle(media), Number(timeSec) || 0);
              return h ? _wrapCanvasHandle(h) : media;
            },
            getFrame: async function(media, timeSec) {
              const h = await __hostAsync.getFrame(_toHandle(media), Number(timeSec) || 0);
              return _wrapCanvasHandle(h);
            },
            drawCover: function(ctxOrHandle, media, x, y, w, h, zoom) {
              const dstH = _toHandle(ctxOrHandle);
              const srcH = _toHandle(media);
              if (!dstH || !srcH) return;
              __host.drawCover(dstH, srcH, +x||0, +y||0, +w||0, +h||0, zoom !== undefined ? (+zoom || 1) : 1);
            },
            runShader: async function(key, outW, outH, fragmentGlsl, texturesMap, uniformsMap) {
              const texHandles = {};
              if (texturesMap && typeof texturesMap === "object") {
                for (const k of Object.keys(texturesMap)) {
                  const th = _toHandle(texturesMap[k]);
                  if (th) texHandles[k] = th;
                }
              }
              const h = await __hostAsync.runShader(
                String(key || "fx"),
                Math.max(2, outW | 0),
                Math.max(2, outH | 0),
                String(fragmentGlsl || ""),
                texHandles,
                uniformsMap || {}
              );
              return _wrapCanvasHandle(h);
            },
            detectBoxes: async function(media, timeSec) {
              const list = await __hostAsync.detectBoxes(_toHandle(media), Number(timeSec) || 0);
              if (!Array.isArray(list)) return [];
              return list.map(_mapToPlain);
            },
            getMediaPipeMask: async function(media, w, h) {
              const rw = Math.max(2, w | 0);
              const rh = Math.max(2, h | 0);
              const res = await __hostAsync.getMediaPipeMask(_toHandle(media), rw, rh);
              return {
                width: Number(_prop(res, "width")) || rw,
                height: Number(_prop(res, "height")) || rh,
                data: _toFloat32(_prop(res, "bytes"))
              };
            },
            segmentMediaPipe: async function(media, w, h, featherOrOpts) {
              let feather = 0.45, hardEdge = false, threshold = 0.5;
              if (typeof featherOrOpts === "number") {
                feather = featherOrOpts;
                if (featherOrOpts <= 0) hardEdge = true;
              } else if (featherOrOpts && typeof featherOrOpts === "object") {
                if (featherOrOpts.feather !== undefined) feather = Number(featherOrOpts.feather);
                if (featherOrOpts.hardEdge !== undefined) hardEdge = !!featherOrOpts.hardEdge;
                if (featherOrOpts.threshold !== undefined) threshold = Number(featherOrOpts.threshold);
              }
              const resH = await __hostAsync.segmentMediaPipe(_toHandle(media), Math.max(2, w | 0), Math.max(2, h | 0), feather, hardEdge, threshold);
              return _wrapCanvasHandle(resH);
            },
            getSamMask: async function(media, w, h, promptOpts) {
              const rw = Math.max(2, w | 0);
              const rh = Math.max(2, h | 0);
              const res = await __hostAsync.getSamMask(_toHandle(media), rw, rh, promptOpts || {});
              return {
                width: Number(_prop(res, "width")) || rw,
                height: Number(_prop(res, "height")) || rh,
                data: _toFloat32(_prop(res, "bytes"))
              };
            },
            segmentSam: async function(media, w, h, promptOpts, featherOrOpts) {
              let feather = 0.45, hardEdge = false, threshold = 0.5;
              if (typeof featherOrOpts === "number") {
                feather = featherOrOpts;
                if (featherOrOpts <= 0) hardEdge = true;
              } else if (featherOrOpts && typeof featherOrOpts === "object") {
                if (featherOrOpts.feather !== undefined) feather = Number(featherOrOpts.feather);
                if (featherOrOpts.hardEdge !== undefined) hardEdge = !!featherOrOpts.hardEdge;
                if (featherOrOpts.threshold !== undefined) threshold = Number(featherOrOpts.threshold);
              }
              const resH = await __hostAsync.segmentSam(_toHandle(media), Math.max(2, w | 0), Math.max(2, h | 0), promptOpts || {}, feather, hardEdge, threshold);
              return _wrapCanvasHandle(resH);
            },
            // Backwards-compatible aliases
            getSubjectMask: async function(media, w, h) {
              return await globalThis.runtime.getMediaPipeMask(media, w, h);
            },
            segmentSubject: async function(media, w, h, featherOrOpts) {
              return await globalThis.runtime.segmentMediaPipe(media, w, h, featherOrOpts);
            },
            chromaKey: function(media, w, h, targetRGB, tolerance, feather) {
              const rgb = Array.isArray(targetRGB) ? targetRGB.map(Number) : [0, 200, 0];
              const resH = __host.chromaKey(
                _toHandle(media),
                Math.max(2, w | 0),
                Math.max(2, h | 0),
                rgb[0] | 0,
                rgb[1] | 0,
                rgb[2] | 0,
                tolerance !== undefined ? Number(tolerance) : 90,
                feather !== undefined ? Number(feather) : 35
              );
              return _wrapCanvasHandle(resH);
            },

            // Dynamic on-the-fly audio extraction & range trimming for clips
            extractAudio: function(clip, startSec, endSec) {
              const h = _toHandle(clip);
              if (startSec !== undefined || endSec !== undefined) {
                return (async function() {
                  const s = Number(startSec) || 0;
                  const e = endSec !== undefined ? Number(endSec) : -1;
                  const res = await __hostAsync.extractAudioRange(h, s, e);
                  return _makeAudioBuffer(res);
                })();
              }
              const res = __host.extractAudio(h);
              return _makeAudioBuffer(res);
            },
            extractAudioRange: async function(clip, startSec, endSec) {
              const h = _toHandle(clip);
              const s = Number(startSec) || 0;
              const e = endSec !== undefined ? Number(endSec) : -1;
              const res = await __hostAsync.extractAudioRange(h, s, e);
              return _makeAudioBuffer(res);
            },

            // Dynamic on-the-fly audio extraction & range trimming for Step 1 Reference Video
            extractReferenceAudio: function(startSec, endSec) {
              if (startSec !== undefined || endSec !== undefined) {
                return (async function() {
                  const s = Number(startSec) || 0;
                  const e = endSec !== undefined ? Number(endSec) : -1;
                  const res = await __hostAsync.extractReferenceAudioRange(s, e);
                  return _makeAudioBuffer(res);
                })();
              }
              const res = __host.extractReferenceAudio();
              return _makeAudioBuffer(res);
            },
            extractReferenceAudioRange: async function(startSec, endSec) {
              const s = Number(startSec) || 0;
              const e = endSec !== undefined ? Number(endSec) : -1;
              const res = await __hostAsync.extractReferenceAudioRange(s, e);
              return _makeAudioBuffer(res);
            },

            // Dynamic on-the-fly audio extraction & range trimming for Step 2A Custom Attached Music/Audio
            extractCustomAudio: function(startSec, endSec) {
              if (startSec !== undefined || endSec !== undefined) {
                return (async function() {
                  const s = Number(startSec) || 0;
                  const e = endSec !== undefined ? Number(endSec) : -1;
                  const res = await __hostAsync.extractCustomAudioRange(s, e);
                  return _makeAudioBuffer(res);
                })();
              }
              const res = __host.extractCustomAudio();
              return _makeAudioBuffer(res);
            },
            extractCustomAudioRange: async function(startSec, endSec) {
              const s = Number(startSec) || 0;
              const e = endSec !== undefined ? Number(endSec) : -1;
              const res = await __hostAsync.extractCustomAudioRange(s, e);
              return _makeAudioBuffer(res);
            },

            // Sub-second in-memory audio buffer slicing helper for JS
            sliceAudioBuffer: function(buf, startSec, endSec) {
              if (!buf) return null;
              if (typeof buf.slice === "function") {
                return buf.slice(startSec, endSec);
              }
              return _makeAudioBuffer(buf);
            },

            setAudioBuffer: function(buf) {
              if (!buf) {
                __host.clearAudioBuffer();
                return;
              }
              if (buf.__directSourceTag && typeof __host.setAudioFromSourceSlice === "function") {
                __host.setAudioFromSourceSlice(
                  String(buf.__directSourceTag),
                  Number(buf.__directStartSec) || 0,
                  buf.__directEndSec !== undefined ? Number(buf.__directEndSec) : -1
                );
                return;
              }
              const extracted = _extractInterleavedBytes(buf);
              if (extracted && extracted.bytes.length > 0) {
                const originTag = buf.__audioSourceTag
                  ? String(buf.__audioSourceTag)
                  : (typeof buf.__audioClipIdx === "number" ? ("clip:" + (buf.__audioClipIdx | 0)) : "");
                __host.setAudioSamples(extracted.bytes, extracted.sampleRate, extracted.channels, originTag);
                return;
              }
              if (typeof buf.__audioClipIdx === "number") {
                __host.setAudioFromClip(buf.__audioClipIdx | 0);
                return;
              }
            }
          };

          // Full procedural Web Audio shim supporting parameters, ramps, oscillators & buffer sources
          globalThis.OfflineAudioContext = function(channels, length, sampleRate) {
            const sr = sampleRate || 44100;
            const chCount = Math.max(1, Math.min(2, (channels | 0) || 1));
            const len = Math.max(1, length | 0);
            const bufData = chCount === 2
              ? [new Float32Array(len), new Float32Array(len)]
              : [new Float32Array(len)];
            const scheduledOscs = [];
            const scheduledSources = [];

            function makeParam(initVal) {
              const p = {
                value: Number(initVal) || 0,
                _events: [],
                setValueAtTime: function(v, t) {
                  this._events.push({ type: "set", v: Number(v) || 0, t: Math.max(0, Number(t) || 0) });
                  return this;
                },
                linearRampToValueAtTime: function(v, t) {
                  this._events.push({ type: "linear", v: Number(v) || 0, t: Math.max(0, Number(t) || 0) });
                  return this;
                },
                exponentialRampToValueAtTime: function(v, t) {
                  this._events.push({ type: "exp", v: Math.max(0.00001, Number(v) || 0.00001), t: Math.max(0, Number(t) || 0) });
                  return this;
                },
                getValAt: function(timeSec) {
                  if (this._events.length === 0) return this.value;
                  const evs = this._events.slice().sort((a, b) => a.t - b.t);
                  if (timeSec <= evs[0].t) return evs[0].v;
                  for (let i = 0; i < evs.length - 1; i++) {
                    const e0 = evs[i];
                    const e1 = evs[i + 1];
                    if (timeSec >= e0.t && timeSec < e1.t) {
                      const dt = e1.t - e0.t;
                      if (dt <= 0.00001) return e1.v;
                      const frac = (timeSec - e0.t) / dt;
                      if (e1.type === "linear") {
                        return e0.v + (e1.v - e0.v) * frac;
                      } else if (e1.type === "exp") {
                        const safe0 = Math.max(0.00001, e0.v);
                        const safe1 = Math.max(0.00001, e1.v);
                        return safe0 * Math.pow(safe1 / safe0, frac);
                      }
                      return e0.v;
                    }
                  }
                  return evs[evs.length - 1].v;
                }
              };
              return p;
            }

            return {
              sampleRate: sr,
              destination: { _isDest: true },
              createBuffer: function(ch, l, s) {
                const cNum = Math.max(1, Math.min(2, (ch | 0) || 1));
                const bLen = Math.max(1, l | 0);
                const bSr = s || sr;
                const chArrs = cNum === 2
                  ? [new Float32Array(bLen), new Float32Array(bLen)]
                  : [new Float32Array(bLen)];
                return {
                  sampleRate: bSr,
                  length: bLen,
                  duration: bLen / bSr,
                  numberOfChannels: cNum,
                  _channels: chArrs,
                  _rawInterleaved: cNum === 1 ? chArrs[0] : null,
                  getChannelData: (c) => chArrs[(c | 0) < cNum ? (c | 0) : 0],
                  slice: function(startSec, endSec) {
                    const sT = Math.max(0, Number(startSec) || 0);
                    const dur = bLen / bSr;
                    const eT = Math.max(sT, endSec !== undefined ? Number(endSec) : dur);
                    const sIdx = Math.min(bLen, Math.floor(sT * bSr));
                    const eIdx = Math.min(bLen, Math.ceil(eT * bSr));
                    const subLen = Math.max(0, eIdx - sIdx);
                    const subInterleaved = new Float32Array(subLen * cNum);
                    for (let i = 0; i < subLen; i++) {
                      for (let c = 0; c < cNum; c++) {
                        subInterleaved[i * cNum + c] = chArrs[c][sIdx + i] || 0;
                      }
                    }
                    return _makeAudioBuffer({
                      sampleRate: bSr,
                      channels: cNum,
                      duration: subLen / bSr,
                      bytes: subInterleaved.buffer
                    });
                  }
                };
              },
              createGain: function() {
                const node = {
                  _type: "gain",
                  gain: makeParam(1),
                  _outputs: [],
                  connect: function(dest) { if (dest) node._outputs.push(dest); return dest; }
                };
                return node;
              },
              createBiquadFilter: function() {
                const flt = {
                  _type: "filter",
                  type: "lowpass",
                  frequency: makeParam(1000),
                  Q: makeParam(1),
                  _outputs: [],
                  connect: function(dest) { if (dest) flt._outputs.push(dest); return dest; }
                };
                return flt;
              },
              createOscillator: function() {
                const osc = {
                  _type: "osc",
                  type: "sine",
                  frequency: makeParam(440),
                  _outputs: [],
                  _t0: 0,
                  _t1: 0.25,
                  connect: function(dest) { if (dest) osc._outputs.push(dest); return dest; },
                  start: function(t) { osc._t0 = Math.max(0, Number(t) || 0); scheduledOscs.push(osc); },
                  stop: function(t) { osc._t1 = Math.max(osc._t0 + 0.01, Number(t) || (osc._t0 + 0.25)); }
                };
                return osc;
              },
              createBufferSource: function() {
                const bs = {
                  _type: "bufferSource",
                  buffer: null,
                  _outputs: [],
                  _t0: 0,
                  _offset: 0,
                  _duration: -1,
                  connect: function(dest) { if (dest) bs._outputs.push(dest); return dest; },
                  start: function(t, offset, duration) {
                    bs._t0 = Math.max(0, Number(t) || 0);
                    bs._offset = Math.max(0, Number(offset) || 0);
                    bs._duration = duration !== undefined ? Number(duration) : -1;
                    scheduledSources.push(bs);
                  },
                  stop: function(t) { bs._stopT = Number(t) || 0; }
                };
                return bs;
              },
              startRendering: async function() {
                const out0 = bufData[0];
                const out1 = chCount === 2 ? bufData[1] : null;

                function resolveNodeGain(node, timeSec) {
                  let factor = 1.0;
                  for (const outNode of (node._outputs || [])) {
                    if (outNode && outNode._type === "gain") {
                      factor *= outNode.gain.getValAt(timeSec);
                      factor *= resolveNodeGain(outNode, timeSec);
                    } else if (outNode && outNode._type === "filter") {
                      factor *= resolveNodeGain(outNode, timeSec);
                    }
                  }
                  return factor;
                }

                // Render oscillators with continuous phase and automated frequency/gain ramps
                for (const osc of scheduledOscs) {
                  const s0 = Math.max(0, Math.floor(osc._t0 * sr));
                  const s1 = Math.min(len, Math.floor((osc._t1 || osc._t0 + 0.25) * sr));
                  let phase = 0.0;
                  for (let i = s0; i < s1; i++) {
                    const curT = i / sr;
                    const freq = Math.max(10, osc.frequency.getValAt(curT));
                    phase += (2 * Math.PI * freq) / sr;
                    if (phase > 2 * Math.PI) phase -= 2 * Math.PI;

                    const ph = phase / (2 * Math.PI);
                    let w = Math.sin(phase);
                    if (osc.type === "triangle") {
                      w = 2 * Math.abs(2 * (ph - Math.floor(ph + 0.5))) - 1;
                    } else if (osc.type === "square") {
                      w = Math.sin(phase) >= 0 ? 1 : -1;
                    } else if (osc.type === "sawtooth") {
                      w = 2 * (ph - Math.floor(ph + 0.5));
                    }

                    const env = Math.min(1, (i - s0) / Math.max(1, sr * 0.008)) *
                                Math.min(1, (s1 - i) / Math.max(1, sr * 0.015));
                    const gainVal = resolveNodeGain(osc, curT);
                    const sample = w * gainVal * 0.22 * env;
                    out0[i] = Math.max(-1, Math.min(1, out0[i] + sample));
                    if (out1) out1[i] = Math.max(-1, Math.min(1, out1[i] + sample));
                  }
                }

                // Render buffer sources with automatic sample-rate and channel adaptation
                for (const bs of scheduledSources) {
                  if (!bs.buffer || !bs.buffer.getChannelData) continue;
                  const srcCh0 = bs.buffer.getChannelData(0);
                  const srcCh1 = (bs.buffer.numberOfChannels > 1) ? bs.buffer.getChannelData(1) : srcCh0;
                  const srcSr = bs.buffer.sampleRate || sr;
                  const srRatio = srcSr / sr;
                  const s0 = Math.max(0, Math.floor(bs._t0 * sr));
                  const offSamples = Math.max(0, Math.floor(bs._offset * srcSr));
                  const maxOutSamples = bs._duration > 0
                    ? Math.floor(bs._duration * sr)
                    : Math.floor((srcCh0.length - offSamples) / Math.max(0.0001, srRatio));
                  const s1 = Math.min(len, s0 + Math.max(0, maxOutSamples));

                  for (let i = s0; i < s1; i++) {
                    const curT = i / sr;
                    const srcIdx = Math.floor(offSamples + (i - s0) * srRatio);
                    if (srcIdx >= 0 && srcIdx < srcCh0.length) {
                      const gainVal = resolveNodeGain(bs, curT);
                      out0[i] = Math.max(-1, Math.min(1, out0[i] + srcCh0[srcIdx] * gainVal));
                      if (out1) {
                        out1[i] = Math.max(-1, Math.min(1, out1[i] + (srcCh1[srcIdx] || 0) * gainVal));
                      }
                    }
                  }
                }

                let interleavedOut = null;
                if (chCount === 1) {
                  interleavedOut = out0;
                } else {
                  interleavedOut = new Float32Array(len * 2);
                  for (let i = 0; i < len; i++) {
                    interleavedOut[i * 2] = out0[i];
                    interleavedOut[i * 2 + 1] = out1[i];
                  }
                }

                return {
                  sampleRate: sr,
                  length: len,
                  duration: len / sr,
                  numberOfChannels: chCount,
                  _channels: bufData,
                  _rawInterleaved: interleavedOut,
                  getChannelData: (c) => bufData[(c | 0) < chCount ? (c | 0) : 0]
                };
              }
            };
          };
          globalThis.AudioContext = globalThis.OfflineAudioContext;
          globalThis.webkitAudioContext = globalThis.OfflineAudioContext;

          globalThis.console = {
            log: function(...a) { __host.log(a.map(String).join(" ")); },
            warn: function(...a) { __host.log("WARN: " + a.map(String).join(" ")); },
            error: function(...a) { __host.log("ERR: " + a.map(String).join(" ")); }
          };
        })();
    """.trimIndent()
}