(function () {
  'use strict';

  const CUSTOM_NAMESPACE = 'urn:x-cast:org.cinito.cast';
  const context = cast.framework.CastReceiverContext.getInstance();
  const playerManager = context.getPlayerManager();

  const hudEl = document.getElementById('cinito-hud');
  const hudStatusEl = document.getElementById('hud-status');
  const hudDetailEl = document.getElementById('hud-detail');
  const subsEl = document.getElementById('cinito-subs');
  const subsTextEl = document.getElementById('cinito-subs-text');
  const subsImgEl = document.getElementById('cinito-subs-img');

  /** Active Blob URLs created from sender-pushed WebVTT payloads, revoked on media change. */
  const activeBlobUrls = new Map();
  /** Live-sniffed MKV subtitle cues keyed by live trackIndex -> Array<{s, e, x, img}>. */
  const liveCuesByTrack = new Map();
  const MAX_LIVE_CUES_PER_TRACK = 300;
  let activeLiveSubTrack = -1;
  let lastRenderedLiveKey = '';
  let liveSubRenderedTelemetrySent = false;
  let liveSubTimer = null;
  let hudHideTimer = null;

  function showHud(status, detail, autoHideMs) {
    if (!hudEl || !hudStatusEl || !hudDetailEl) return;
    hudStatusEl.textContent = status || '';
    hudDetailEl.textContent = detail || '';
    hudEl.classList.remove('hidden');
    if (hudHideTimer) {
      clearTimeout(hudHideTimer);
      hudHideTimer = null;
    }
    if (autoHideMs && autoHideMs > 0) {
      hudHideTimer = setTimeout(function () {
        hudEl.classList.add('hidden');
      }, autoHideMs);
    }
  }

  function hideHud() {
    if (hudHideTimer) {
      clearTimeout(hudHideTimer);
      hudHideTimer = null;
    }
    if (hudEl) hudEl.classList.add('hidden');
  }

  function revokeAllBlobUrls() {
    activeBlobUrls.forEach(function (url) {
      try {
        URL.revokeObjectURL(url);
      } catch (_) {}
    });
    activeBlobUrls.clear();
  }

  function sendTelemetry(eventName, payload) {
    try {
      context.sendCustomMessage(CUSTOM_NAMESPACE, undefined, {
        type: 'TELEMETRY',
        event: eventName,
        tsMs: Date.now(),
        payload: payload || {},
      });
    } catch (_) {}
  }

  function collectTrackSummary() {
    const audioTracks = [];
    const textTracks = [];
    try {
      const atm = playerManager.getAudioTracksManager();
      if (atm && typeof atm.getTracks === 'function') {
        atm.getTracks().forEach(function (t) {
          audioTracks.push({
            trackId: t.trackId,
            name: t.name || '',
            language: t.language || '',
          });
        });
      }
    } catch (_) {}
    try {
      const ttm = playerManager.getTextTracksManager();
      if (ttm && typeof ttm.getTracks === 'function') {
        ttm.getTracks().forEach(function (t) {
          textTracks.push({
            trackId: t.trackId,
            name: t.name || '',
            language: t.language || '',
          });
        });
      }
    } catch (_) {}
    return { audioTracks: audioTracks, textTracks: textTracks };
  }

  function handleLoadSubtitleBlob(data) {
    const vttText = typeof data.vttText === 'string' ? data.vttText : '';
    const trackId = Number(data.trackId) || 1000;
    if (!vttText) return;

    const existingUrl = activeBlobUrls.get(trackId);
    if (existingUrl) {
      try {
        URL.revokeObjectURL(existingUrl);
      } catch (_) {}
    }

    const blob = new Blob([vttText], { type: 'text/vtt;charset=utf-8' });
    const blobUrl = URL.createObjectURL(blob);
    activeBlobUrls.set(trackId, blobUrl);

    try {
      const ttm = playerManager.getTextTracksManager();
      const track = ttm.createTrack();
      track.trackId = trackId;
      track.trackContentType = 'text/vtt';
      track.trackContentId = blobUrl;
      track.name = data.name || 'Subtítulos';
      track.language = data.language || 'und';
      ttm.addTracks([track]);
      if (data.active !== false) {
        ttm.setActiveByIds([trackId]);
      }
      sendTelemetry('SUBTITLE_BLOB_APPLIED', {
        trackId: trackId,
        bytes: vttText.length,
        active: data.active !== false,
      });
    } catch (err) {
      sendTelemetry('SUBTITLE_BLOB_ERROR', {
        trackId: trackId,
        error: String(err && err.message ? err.message : err),
      });
    }
  }

  function clearLiveSubtitlesState() {
    activeLiveSubTrack = -1;
    liveCuesByTrack.clear();
    lastRenderedLiveKey = '';
    liveSubRenderedTelemetrySent = false;
    if (subsTextEl) {
      subsTextEl.textContent = '';
      subsTextEl.classList.add('hidden');
    }
    if (subsImgEl) {
      subsImgEl.removeAttribute('src');
      subsImgEl.classList.add('hidden');
    }
    if (subsEl) subsEl.classList.add('hidden');
  }

  function hideLiveSubElements() {
    if (lastRenderedLiveKey !== '') {
      lastRenderedLiveKey = '';
      if (subsTextEl) {
        subsTextEl.textContent = '';
        subsTextEl.classList.add('hidden');
      }
      if (subsImgEl) {
        subsImgEl.removeAttribute('src');
        subsImgEl.classList.add('hidden');
      }
    }
    if (subsEl) subsEl.classList.add('hidden');
  }

  function renderLiveSubtitleNow() {
    if (!subsEl || !subsTextEl) return;
    if (activeLiveSubTrack < 0) {
      hideLiveSubElements();
      return;
    }
    const cues = liveCuesByTrack.get(activeLiveSubTrack);
    if (!cues || cues.length === 0) {
      hideLiveSubElements();
      return;
    }
    const nowSec = typeof playerManager.getCurrentTimeSec === 'function'
      ? playerManager.getCurrentTimeSec()
      : 0;
    const nowMs = Math.floor((nowSec || 0) * 1000);
    let activeImg = '';
    let activeImgStartMs = -1;
    const activeLines = [];
    for (let i = 0; i < cues.length; i++) {
      const c = cues[i];
      if (nowMs >= c.s && nowMs <= c.e) {
        if (c.img) {
          activeImg = c.img;
          activeImgStartMs = c.s;
        } else if (c.x) {
          activeLines.push(c.x);
        }
      }
    }
    if (activeImg && subsImgEl) {
      const key = 'img:' + activeImgStartMs + ':' + activeImg.length;
      if (key !== lastRenderedLiveKey) {
        lastRenderedLiveKey = key;
        subsTextEl.textContent = '';
        subsTextEl.classList.add('hidden');
        subsImgEl.src = activeImg;
        subsImgEl.classList.remove('hidden');
        subsEl.classList.remove('hidden');
        if (!liveSubRenderedTelemetrySent) {
          liveSubRenderedTelemetrySent = true;
          sendTelemetry('LIVE_SUB_RENDERED', {
            kind: 'pgs',
            trackIndex: activeLiveSubTrack,
            nowMs: nowMs,
            bytes: activeImg.length,
          });
        }
      }
      return;
    }
    const nextText = activeLines.join('\n');
    const key = 'txt:' + nextText;
    if (key !== lastRenderedLiveKey) {
      lastRenderedLiveKey = key;
      if (subsImgEl) {
        subsImgEl.removeAttribute('src');
        subsImgEl.classList.add('hidden');
      }
      if (nextText) {
        subsTextEl.textContent = nextText;
        subsTextEl.classList.remove('hidden');
        subsEl.classList.remove('hidden');
        if (!liveSubRenderedTelemetrySent) {
          liveSubRenderedTelemetrySent = true;
          sendTelemetry('LIVE_SUB_RENDERED', {
            kind: 'text',
            trackIndex: activeLiveSubTrack,
            nowMs: nowMs,
            sample: nextText.slice(0, 60),
          });
        }
      } else {
        subsTextEl.textContent = '';
        subsTextEl.classList.add('hidden');
        subsEl.classList.add('hidden');
      }
    }
  }

  function ensureLiveSubTimer() {
    if (liveSubTimer) return;
    liveSubTimer = setInterval(renderLiveSubtitleNow, 120);
  }

  function handlePushLiveCues(data) {
    const incoming = Array.isArray(data.cues) ? data.cues : [];
    if (incoming.length === 0) return;
    for (let i = 0; i < incoming.length; i++) {
      const item = incoming[i];
      if (!item || typeof item.t !== 'number' || typeof item.s !== 'number') {
        continue;
      }
      let arr = liveCuesByTrack.get(item.t);
      if (!arr) {
        arr = [];
        liveCuesByTrack.set(item.t, arr);
      }
      if (item.clr === true) {
        // Exact PGS clear timestamp: close any active cue started at or before item.s
        for (let j = arr.length - 1; j >= Math.max(0, arr.length - 8); j--) {
          if (arr[j].s <= item.s && arr[j].e > item.s) {
            arr[j].e = item.s;
          }
        }
        continue;
      }
      if (typeof item.e !== 'number') continue;
      const x = typeof item.x === 'string' ? item.x : '';
      const img = typeof item.img === 'string' ? item.img : '';
      if (!x && !img) continue;
      let dup = false;
      for (let j = arr.length - 1; j >= Math.max(0, arr.length - 16); j--) {
        if (arr[j].s === item.s && (img ? arr[j].img.length === img.length : arr[j].x === x)) {
          dup = true;
          break;
        }
      }
      if (!dup) {
        arr.push({ s: item.s, e: item.e, x: x, img: img });
        if (arr.length > MAX_LIVE_CUES_PER_TRACK) {
          arr.splice(0, arr.length - MAX_LIVE_CUES_PER_TRACK);
        }
      }
    }
    ensureLiveSubTimer();
    renderLiveSubtitleNow();
  }

  function handleSetLiveSubtitleTrack(data) {
    const nextTrack = typeof data.trackIndex === 'number' ? data.trackIndex : -1;
    activeLiveSubTrack = nextTrack;
    lastRenderedLiveKey = '';
    liveSubRenderedTelemetrySent = false;
    if (nextTrack >= 0) {
      ensureLiveSubTimer();
    }
    renderLiveSubtitleNow();
    const cachedCount = nextTrack >= 0 && liveCuesByTrack.get(nextTrack)
      ? liveCuesByTrack.get(nextTrack).length
      : 0;
    sendTelemetry('LIVE_SUB_TRACK_SET', {
      trackIndex: nextTrack,
      cachedCues: cachedCount,
    });
  }

  function handleClearSubtitles() {
    try {
      const ttm = playerManager.getTextTracksManager();
      ttm.setActiveByIds([]);
      sendTelemetry('SUBTITLES_CLEARED', {});
    } catch (_) {}
  }

  function handleSelectAudioTrack(data) {
    try {
      const atm = playerManager.getAudioTracksManager();
      if (!atm) return;
      if (typeof data.trackId === 'number') {
        atm.setActiveById(data.trackId);
      } else if (typeof data.index === 'number') {
        const tracks = typeof atm.getTracks === 'function' ? atm.getTracks() : [];
        const target = tracks[data.index];
        if (target && typeof target.trackId === 'number') {
          atm.setActiveById(target.trackId);
        }
      } else if (typeof data.language === 'string' && data.language) {
        atm.setActiveByLanguage(data.language);
      }
      sendTelemetry('AUDIO_TRACK_SELECTED', {
        trackId: data.trackId || null,
        index: typeof data.index === 'number' ? data.index : null,
        language: data.language || null,
      });
    } catch (err) {
      sendTelemetry('AUDIO_TRACK_ERROR', {
        error: String(err && err.message ? err.message : err),
      });
    }
  }

  context.addCustomMessageListener(CUSTOM_NAMESPACE, function (event) {
    const data = event && event.data ? event.data : {};
    switch (data.type) {
      case 'PING':
        sendTelemetry('PONG', { userAgent: navigator.userAgent });
        break;
      case 'LOAD_SUBTITLE_BLOB':
        handleLoadSubtitleBlob(data);
        break;
      case 'CLEAR_SUBTITLES':
        handleClearSubtitles();
        break;
      case 'SELECT_AUDIO_TRACK':
        handleSelectAudioTrack(data);
        break;
      case 'PUSH_LIVE_CUES':
        handlePushLiveCues(data);
        break;
      case 'SET_LIVE_SUBTITLE_TRACK':
        handleSetLiveSubtitleTrack(data);
        break;
      default:
        break;
    }
  });

  playerManager.setMessageInterceptor(
    cast.framework.messages.MessageType.LOAD,
    function (loadRequestData) {
      revokeAllBlobUrls();
      clearLiveSubtitlesState();
      const title =
        loadRequestData &&
        loadRequestData.media &&
        loadRequestData.media.metadata &&
        loadRequestData.media.metadata.title;
      showHud('Cargando…', title || '', 8000);
      sendTelemetry('LOAD_INTERCEPTED', {
        contentType: loadRequestData && loadRequestData.media ? loadRequestData.media.contentType : null,
        streamType: loadRequestData && loadRequestData.media ? loadRequestData.media.streamType : null,
      });
      return loadRequestData;
    }
  );

  playerManager.addEventListener(
    cast.framework.events.EventType.PLAYER_LOAD_COMPLETE,
    function () {
      hideHud();
      const summary = collectTrackSummary();
      sendTelemetry('PLAYER_LOAD_COMPLETE', {
        audioCount: summary.audioTracks.length,
        textCount: summary.textTracks.length,
        audioTracks: summary.audioTracks,
        textTracks: summary.textTracks,
        userAgent: navigator.userAgent,
      });
    }
  );

  playerManager.addEventListener(
    cast.framework.events.EventType.PLAYING,
    function () {
      hideHud();
    }
  );

  playerManager.addEventListener(
    cast.framework.events.EventType.BUFFERING,
    function (ev) {
      if (ev && ev.isBuffering) {
        showHud('Cargando buffer…', '', 0);
      } else {
        hideHud();
      }
    }
  );

  playerManager.addEventListener(
    cast.framework.events.EventType.ERROR,
    function (event) {
      const code = event ? event.detailedErrorCode : null;
      const reason = event && event.error ? String(event.error) : 'Error de reproducción';
      showHud('No se pudo reproducir el video', 'Código: ' + (code || 'desconocido'), 15000);
      sendTelemetry('PLAYER_ERROR', {
        detailedErrorCode: code,
        error: reason,
        userAgent: navigator.userAgent,
      });
    }
  );

  const options = new cast.framework.CastReceiverOptions();
  options.disableIdleTimeout = false;
  options.maxInactivity = 3600;
  options.customNamespaces = {};
  options.customNamespaces[CUSTOM_NAMESPACE] = cast.framework.system.MessageType.JSON;

  context.start(options);
  sendTelemetry('RECEIVER_READY', { userAgent: navigator.userAgent });
})();
