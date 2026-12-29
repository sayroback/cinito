(function () {
  'use strict';

  const CUSTOM_NAMESPACE = 'urn:x-cast:org.cinito.cast';
  const context = cast.framework.CastReceiverContext.getInstance();
  const playerManager = context.getPlayerManager();

  const hudEl = document.getElementById('cinito-hud');
  const hudStatusEl = document.getElementById('hud-status');
  const hudDetailEl = document.getElementById('hud-detail');

  /** Active Blob URLs created from sender-pushed WebVTT payloads, revoked on media change. */
  const activeBlobUrls = new Map();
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
      } else if (typeof data.language === 'string' && data.language) {
        atm.setActiveByLanguage(data.language);
      }
      sendTelemetry('AUDIO_TRACK_SELECTED', {
        trackId: data.trackId || null,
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
      default:
        break;
    }
  });

  playerManager.setMessageInterceptor(
    cast.framework.messages.MessageType.LOAD,
    function (loadRequestData) {
      revokeAllBlobUrls();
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
