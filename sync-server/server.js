'use strict';

const fs = require('fs');
const path = require('path');
const http = require('http');
const crypto = require('crypto');
const { URL } = require('url');
const { WebSocketServer, WebSocket } = require('ws');

// Optional local .env file loader (zero dependencies; never overrides explicit process.env)
try {
  const envPath = path.join(__dirname, '.env');
  if (fs.existsSync(envPath)) {
    const raw = fs.readFileSync(envPath, 'utf8');
    for (const line of raw.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed || trimmed.startsWith('#')) continue;
      const eq = trimmed.indexOf('=');
      if (eq <= 0) continue;
      const k = trimmed.slice(0, eq).trim();
      const v = trimmed.slice(eq + 1).trim();
      if (k && !(k in process.env)) process.env[k] = v;
    }
  }
} catch {}

const PORT = parseInt(process.env.PORT || '8765', 10);
const HOST = process.env.HOST || '127.0.0.1';
const ACCESS_KEY = String(process.env.ACCESS_KEY || '').trim();
const ALLOW_PUBLIC_OPEN = String(process.env.ALLOW_PUBLIC_OPEN || '').toLowerCase() === 'true';
const MAX_ROOMS = parseInt(process.env.MAX_ROOMS || '8', 10);
const MAX_ROOM_MEMBERS = 8;
const MAX_ONLINE_USERS = parseInt(process.env.MAX_ONLINE_USERS || '24', 10);
const AUTH_TIMEOUT_MS = 5000;
const MAX_CONN_PER_MIN_PER_IP = 40;
const MAX_MSGS_PER_SEC_PER_SOCKET = 30;
const MAX_BAD_AUTH_PER_IP = 5;
const BAN_DURATION_MS = 15 * 60 * 1000; // 15-minute brute-force IP lockout
const ROOM_IDLE_TTL_MS = 6 * 60 * 60 * 1000; // 6h stale room sweep
const ROOM_EMPTY_GRACE_MS = 180 * 1000; // 3m grace period when app goes to background
const HOST_RECLAIM_GRACE_MS = 30 * 1000; // 30s before promoting another member if host drops
const HTTP_CLIENT_TTL_MS = 45 * 1000; // 45s inactive HTTP/PC member sweep
const MAX_HTTP_BODY_BYTES = 8 * 1024; // 8 KiB strict cap

// Fail-closed startup guard: refuse accidental open deployment without strong ACCESS_KEY
if (!ALLOW_PUBLIC_OPEN && ACCESS_KEY.length < 16) {
  console.error('[FATAL] ACCESS_KEY must be set and at least 16 characters long (32+ recommended)!');
  console.error('        Example: ACCESS_KEY="$(openssl rand -hex 16)" node server.js');
  console.error('        (Set ALLOW_PUBLIC_OPEN=true only for isolated local LAN/Tailscale tests.)');
  process.exit(1);
}

const VELOX_ID_RE = /^VLX-[A-Z0-9]{4,8}$/;
const HEX_COLOR_RE = /^#[0-9A-Fa-f]{6}$/;

process.on('uncaughtException', (err) => {
  console.error('[uncaughtException]', err?.stack || err?.message || err);
});
process.on('unhandledRejection', (reason) => {
  console.error('[unhandledRejection]', reason);
});

// Ephemeral in-memory state ONLY — ZERO disk writes, ZERO media files, ZERO DB.
const rooms = new Map();           // roomCode -> { code, hostId, hostOnlyControl, members: Map, state, seq, updatedAt, waiters: Set }
const onlineByVeloxId = new Map(); // veloxId -> client
const pendingInvitesByVeloxId = new Map(); // veloxId -> { fromName, fromVeloxId, fromStatusBadge, fromAvatarRingHex, roomCode, trackTitle, expiresAtMs }
const httpClients = new Map();     // clientId -> client (for C++20 Desktop HTTP long-poll clients)
const ipHits = new Map();          // ip -> { count, windowStart }
const ipBans = new Map();          // ip -> { fails, bannedUntil }

function nowMs() {
  return Date.now();
}

function isLoopbackAddress(addr) {
  const s = String(addr || '').trim();
  return s === '127.0.0.1' || s === '::1' || s === '::ffff:127.0.0.1';
}

function resolveRemoteIp(req) {
  const peer = String(req.socket?.remoteAddress || 'unknown');
  // Trust X-Real-IP / X-Forwarded-For ONLY when proxied via local Nginx/Caddy on loopback!
  // Use the RIGHTMOST XFF entry (appended by our trusted reverse proxy) so clients cannot spoof!
  if (isLoopbackAddress(peer)) {
    const realIp = String(req.headers['x-real-ip'] || '').trim();
    if (realIp) return realIp;
    const xffParts = String(req.headers['x-forwarded-for'] || '').split(',').map(s => s.trim()).filter(Boolean);
    if (xffParts.length > 0) return xffParts[xffParts.length - 1];
  }
  return peer;
}

function verifyAccessKey(provided) {
  if (!ACCESS_KEY && ALLOW_PUBLIC_OPEN) return true;
  const a = Buffer.from(ACCESS_KEY, 'utf8');
  const b = Buffer.from(String(provided || '').trim(), 'utf8');
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
}

function isIpBanned(ip) {
  const rec = ipBans.get(ip);
  if (!rec) return false;
  if (rec.bannedUntil && nowMs() < rec.bannedUntil) return true;
  if (rec.bannedUntil && nowMs() >= rec.bannedUntil) {
    ipBans.delete(ip);
  }
  return false;
}

function recordBadAuth(ip) {
  if (ipBans.size >= 2048 && !ipBans.has(ip)) {
    const firstKey = ipBans.keys().next().value;
    if (firstKey !== undefined) ipBans.delete(firstKey);
  }
  const now = nowMs();
  const rec = ipBans.get(ip) || { fails: 0, bannedUntil: 0, lastFailMs: now };
  rec.fails += 1;
  rec.lastFailMs = now;
  if (rec.fails >= MAX_BAD_AUTH_PER_IP) {
    rec.bannedUntil = now + BAN_DURATION_MS;
    console.warn(`[security] IP ${ip} locked out for 15m after ${rec.fails} bad ACCESS_KEY attempts`);
  }
  ipBans.set(ip, rec);
}

function checkIpRateLimit(ip) {
  const now = nowMs();
  const entry = ipHits.get(ip);
  if (!entry || now - entry.windowStart > 60_000) {
    ipHits.set(ip, { count: 1, windowStart: now });
    return true;
  }
  entry.count += 1;
  return entry.count <= MAX_CONN_PER_MIN_PER_IP;
}

function sanitizeVeloxId(raw) {
  const clean = String(raw || '').trim().toUpperCase();
  return VELOX_ID_RE.test(clean) ? clean : '';
}

function generateRoomCode() {
  for (let i = 0; i < 32; i++) {
    const code = String(crypto.randomInt(100000, 1000000));
    if (!rooms.has(code)) return code;
  }
  return String(Date.now()).slice(-6);
}

function safeSend(ws, obj) {
  if (ws && ws.readyState === WebSocket.OPEN) {
    try {
      ws.send(JSON.stringify(obj));
    } catch (err) {
      console.error('[send-error]', err.message);
    }
  }
}

function memberList(room) {
  const list = [];
  for (const m of room.members.values()) {
    list.push({
      id: m.id,
      veloxId: m.veloxId || '',
      name: m.name,
      bio: m.bio || '',
      statusBadge: m.statusBadge || '',
      avatarRingHex: m.avatarRingHex || '',
      avatarB64: m.avatarB64 || '',
      pinnedTrack: m.pinnedTrack || null,
      isHost: m.id === room.hostId
    });
  }
  return list;
}

function roomSnapshotPayload(room, clientId = '') {
  return {
    roomCode: room.code,
    clientId,
    hostId: room.hostId,
    hostOnlyControl: room.hostOnlyControl,
    members: memberList(room),
    state: room.state,
    chat: room.chat || [],
    queue: room.queue || [],
    seq: room.seq,
    lastReaction: room.lastReaction || '',
    serverTimeMs: nowMs()
  };
}

function wakeHttpWaiters(room) {
  if (!room || !room.waiters || room.waiters.size === 0) return;
  const waiters = Array.from(room.waiters);
  room.waiters.clear();
  for (const w of waiters) {
    clearTimeout(w.timer);
    if (!w.res.writableEnded) {
      w.res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
      w.res.end(JSON.stringify(roomSnapshotPayload(room, w.clientId)));
    }
  }
}

function broadcastRoom(room, obj, excludeClientId = null) {
  room.seq = (room.seq || 0) + 1;
  room.updatedAt = nowMs();
  for (const [cid, member] of room.members.entries()) {
    if (excludeClientId && cid === excludeClientId) continue;
    if (member.ws) safeSend(member.ws, obj);
  }
  wakeHttpWaiters(room);
}

function sanitizeHexColor(raw) {
  const clean = String(raw || '').trim();
  return HEX_COLOR_RE.test(clean) ? clean.toUpperCase() : '';
}

function sanitizeAvatarB64(raw) {
  const clean = String(raw || '').trim();
  if (!clean || clean.length > 220_000) return '';
  return /^[A-Za-z0-9+/=]+$/.test(clean) ? clean : '';
}

function sanitizePinnedTrack(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const videoId = String(raw.videoId || '').trim().slice(0, 64);
  const title = String(raw.title || '').trim().slice(0, 140);
  if (!videoId || !title) return null;
  return {
    videoId,
    title,
    artist: String(raw.artist || '').trim().slice(0, 100),
    thumbnailUrl: String(raw.thumbnailUrl || '').trim().slice(0, 260)
  };
}

function sanitizeQueueItem(raw, addedById, addedByName) {
  if (!raw || typeof raw !== 'object') return null;
  const videoId = String(raw.videoId || '').trim().slice(0, 64);
  const title = String(raw.title || '').trim().slice(0, 160);
  if (!videoId || !title) return null;
  return {
    videoId,
    title,
    artist: String(raw.artist || '').trim().slice(0, 120),
    durationSeconds: Math.max(0, Number(raw.durationSeconds || 0)),
    thumbnailUrl: String(raw.thumbnailUrl || '').trim().slice(0, 260),
    addedById: String(addedById || ''),
    addedByName: String(addedByName || 'Listener').slice(0, 24)
  };
}

function presencePayloadFor(c) {
  return {
    veloxId: c.veloxId,
    name: c.name,
    bio: c.bio || '',
    statusBadge: c.statusBadge || '',
    avatarRingHex: c.avatarRingHex || '',
    avatarB64: c.avatarB64 || '',
    pinnedTrack: c.pinnedTrack || null,
    online: true,
    roomCode: c.roomCode || '',
    trackTitle: c.nowPlayingTitle || '',
    trackArtist: c.nowPlayingArtist || '',
    isPlaying: Boolean(c.isPlaying)
  };
}

function sendOnlineDirectoryTo(client) {
  if (!client.ws || !client.authenticated) return;
  const users = [];
  for (const other of onlineByVeloxId.values()) {
    if (other.id === client.id) continue;
    if (!other.ws || other.ws.readyState !== WebSocket.OPEN) continue;
    users.push(presencePayloadFor(other));
  }
  safeSend(client.ws, {
    type: 'ONLINE_USERS_SNAPSHOT',
    users,
    serverTimeMs: nowMs()
  });
}

function broadcastOnlineDirectory() {
  const now = nowMs();
  const active = [];
  for (const c of onlineByVeloxId.values()) {
    if (c.authenticated && c.ws && c.ws.readyState === WebSocket.OPEN) {
      active.push(c);
    }
  }
  for (const recipient of active) {
    const users = [];
    for (const other of active) {
      if (other.id === recipient.id) continue;
      users.push(presencePayloadFor(other));
    }
    safeSend(recipient.ws, {
      type: 'ONLINE_USERS_SNAPSHOT',
      users,
      serverTimeMs: now
    });
  }
}

function notifyWatchersOf(targetClient, isOnline) {
  if (!targetClient.veloxId) return;
  // Never let a superseded/replaced zombie socket overwrite live presence of the active socket!
  const current = onlineByVeloxId.get(targetClient.veloxId);
  if (isOnline && current && current.id !== targetClient.id) return;
  const payload = isOnline
    ? presencePayloadFor(targetClient)
    : {
        veloxId: targetClient.veloxId,
        name: targetClient.name,
        bio: '',
        statusBadge: '',
        avatarRingHex: '',
        online: false,
        roomCode: '',
        trackTitle: '',
        trackArtist: '',
        isPlaying: false
      };

  for (const other of onlineByVeloxId.values()) {
    if (other.id === targetClient.id) continue;
    if (other.watchList && other.watchList.has(targetClient.veloxId)) {
      safeSend(other.ws, {
        type: 'FRIEND_PRESENCE',
        friend: payload,
        serverTimeMs: nowMs()
      });
    }
  }
  broadcastOnlineDirectory();
}

function sendWatchSnapshotTo(client) {
  if (!client.ws) return;
  const friends = [];
  for (const fid of client.watchList) {
    const target = onlineByVeloxId.get(fid);
    if (target) {
      friends.push(presencePayloadFor(target));
    } else {
      friends.push({
        veloxId: fid,
        name: '',
        online: false,
        roomCode: '',
        trackTitle: '',
        trackArtist: '',
        isPlaying: false
      });
    }
  }
  safeSend(client.ws, {
    type: 'FRIENDS_SNAPSHOT',
    friends,
    serverTimeMs: nowMs()
  });
}

function requestFreshStateFromHost(room) {
  if (!room || !room.hostId) return;
  const host = room.members.get(room.hostId);
  if (host && host.ws) {
    safeSend(host.ws, {
      type: 'REQUEST_STATE',
      roomCode: room.code,
      serverTimeMs: nowMs()
    });
  }
}

function leaveCurrentRoom(client, options = {}) {
  const explicit = Boolean(options.explicit);
  const code = client.roomCode;
  if (!code) return;
  const room = rooms.get(code);
  client.roomCode = null;
  if (!room) {
    notifyWatchersOf(client, true);
    return;
  }

  const wasHost = room.hostId === client.id;
  if (!room.members.delete(client.id)) {
    notifyWatchersOf(client, true);
    return;
  }

  if (room.members.size === 0) {
    if (explicit) {
      wakeHttpWaiters(room);
      rooms.delete(code);
    } else {
      // Transient drop (app backgrounded / mobile network switch): keep room alive during grace window!
      room.emptySinceMs = nowMs();
      room.updatedAt = nowMs();
      if (wasHost) {
        room.hostId = '';
        room.hostDisconnectedAtMs = nowMs();
      }
      wakeHttpWaiters(room);
    }
  } else {
    room.emptySinceMs = 0;
    if (wasHost) {
      if (explicit) {
        const nextHost = room.members.values().next().value;
        room.hostId = nextHost.id;
        room.originalHostVeloxId = nextHost.veloxId || '';
        room.hostDisconnectedAtMs = 0;
      } else {
        // Brief grace so host switching to WhatsApp/Instagram doesn't lose control immediately
        room.hostId = '';
        room.hostDisconnectedAtMs = nowMs();
      }
    }
    broadcastRoom(room, {
      type: 'ROOM_MEMBERS',
      roomCode: room.code,
      hostId: room.hostId,
      hostOnlyControl: room.hostOnlyControl,
      members: memberList(room),
      serverTimeMs: nowMs()
    });
  }
  notifyWatchersOf(client, true);
}

function createRoomFor(client, displayName, hostOnlyControl, requestedCode = '') {
  if (rooms.size >= MAX_ROOMS && !client.roomCode) {
    return { error: 'Server room capacity reached' };
  }
  leaveCurrentRoom(client, { explicit: true });
  client.name = String(displayName || client.name || 'Host').trim().slice(0, 24) || 'Host';
  const cleanReq = String(requestedCode || '').replace(/\D/g, '').slice(0, 6);
  const code = (cleanReq.length === 6 && !rooms.has(cleanReq)) ? cleanReq : generateRoomCode();
  const room = {
    code,
    hostId: client.id,
    originalHostVeloxId: client.veloxId || '',
    hostDisconnectedAtMs: 0,
    emptySinceMs: 0,
    hostOnlyControl: hostOnlyControl !== false,
    members: new Map([[client.id, client]]),
    state: null,
    chat: [],
    queue: [],
    seq: 1,
    stateSeq: 0,
    lastExplicitStateAtMs: 0,
    lastReaction: '',
    updatedAt: nowMs(),
    waiters: new Set()
  };
  rooms.set(code, room);
  client.roomCode = code;
  notifyWatchersOf(client, true);
  return { room };
}

function joinRoomFor(client, rawCode, displayName, options = {}) {
  const preferHost = Boolean(options.preferHost);
  const allowRecreate = Boolean(options.allowRecreate);
  const hostOnlyControl = options.hostOnlyControl !== false;
  const code = String(rawCode || '').replace(/\D/g, '').slice(0, 6);
  if (code.length !== 6) return { error: `Room ${code || '?'} not found` };

  if (client.roomCode && client.roomCode !== code) {
    leaveCurrentRoom(client, { explicit: true });
  }

  let room = rooms.get(code);
  if (!room) {
    if (allowRecreate && preferHost) {
      return createRoomFor(client, displayName, hostOnlyControl, code);
    }
    return { error: `Room ${code} not found` };
  }

  // Deduplicate stale member entry with same veloxId (e.g. half-open mobile socket not closed yet)
  if (client.veloxId) {
    for (const [cid, member] of Array.from(room.members.entries())) {
      if (cid !== client.id && member.veloxId === client.veloxId) {
        room.members.delete(cid);
        if (room.hostId === cid) room.hostId = '';
        try { if (member.ws) member.ws.terminate(); } catch {}
      }
    }
  }

  if (!room.members.has(client.id) && room.members.size >= MAX_ROOM_MEMBERS) {
    return { error: 'Room is full' };
  }

  client.name = String(displayName || client.name || 'Guest').trim().slice(0, 24) || 'Guest';
  const wasEmpty = room.members.size === 0;
  room.members.set(client.id, client);
  room.emptySinceMs = 0;
  client.roomCode = code;

  // Restore Host cleanly if original host rejoined, or promote guest only after host grace expires
  const matchesOriginalHost = Boolean(
    client.veloxId && room.originalHostVeloxId && client.veloxId === room.originalHostVeloxId
  );
  const hostInGrace = Boolean(
    !room.hostId &&
    room.originalHostVeloxId &&
    room.hostDisconnectedAtMs &&
    (nowMs() - room.hostDisconnectedAtMs < HOST_RECLAIM_GRACE_MS)
  );
  if (matchesOriginalHost || (preferHost && !room.hostId) || (!room.hostId && !hostInGrace)) {
    room.hostId = client.id;
    room.hostDisconnectedAtMs = 0;
    if (client.veloxId && (!room.originalHostVeloxId || matchesOriginalHost)) {
      room.originalHostVeloxId = client.veloxId;
    }
  }

  broadcastRoom(room, {
    type: 'ROOM_MEMBERS',
    roomCode: code,
    hostId: room.hostId,
    hostOnlyControl: room.hostOnlyControl,
    members: memberList(room),
    serverTimeMs: nowMs()
  }, client.id);

  // If a guest joined while host is present, nudge host to push its exact live playback state immediately!
  if (room.hostId && room.hostId !== client.id) {
    requestFreshStateFromHost(room);
  }

  notifyWatchersOf(client, true);
  return { room };
}

function updateRoomStateFrom(client, msg, isHeartbeat) {
  const room = client.roomCode ? rooms.get(client.roomCode) : null;
  if (!room) return { error: 'Not in an active room' };
  if (room.hostOnlyControl && room.hostId !== client.id) return { ignored: true, room };
  // Single Heartbeat Authority: only the active Host emits periodic heartbeats.
  // Non-host members in open-control mode still send explicit UPDATE_STATE (track switch/seek/play/pause)!
  if (isHeartbeat && room.hostId && room.hostId !== client.id) return { ignored: true, room };

  const serverNow = nowMs();
  const nextVideoIdClean = String(msg.videoId || '').slice(0, 64);
  if (!nextVideoIdClean) return { error: 'videoId required' };

  // Never allow a delayed/in-flight HEARTBEAT for an older track to overwrite a recent explicit track switch!
  if (isHeartbeat && room.state && room.state.videoId && room.state.videoId !== nextVideoIdClean &&
      (serverNow - (room.lastExplicitStateAtMs || 0)) < 10_000) {
    return { ignored: true, room };
  }

  // Compensate for mobile uplink stalls using sender's NTP-aligned sample timestamp (strictly bounded)
  const rawSampled = Number(msg.sampledAtServerTimeMs);
  const effectiveTimestamp = (Number.isFinite(rawSampled) &&
      rawSampled >= serverNow - 4_000 &&
      rawSampled <= serverNow + 250)
    ? Math.round(rawSampled)
    : serverNow;

  const rawNextVid = String(msg.nextVideoId || '').trim();
  const nextVideoId = /^[a-zA-Z0-9_-]{11}$/.test(rawNextVid) ? rawNextVid : '';
  room.stateSeq = (room.stateSeq || 0) + 1;
  if (!isHeartbeat) {
    room.lastExplicitStateAtMs = serverNow;
  }
  const nextState = {
    videoId: nextVideoIdClean,
    nextVideoId,
    title: String(msg.title || '').slice(0, 180),
    artist: String(msg.artist || '').slice(0, 120),
    durationSeconds: Math.max(0, Number(msg.durationSeconds || 0)),
    thumbnailUrl: String(msg.thumbnailUrl || '').slice(0, 260),
    isPlaying: Boolean(msg.isPlaying),
    isVideoMode: Boolean(msg.isVideoMode),
    positionMs: Math.max(0, Number(msg.positionMs || 0)),
    updatedAtServerTimeMs: effectiveTimestamp,
    senderId: client.id,
    senderName: client.name,
    isHeartbeat: Boolean(isHeartbeat),
    stateSeq: room.stateSeq
  };

  room.state = nextState;
  const presenceChanged =
    client.nowPlayingTitle !== nextState.title ||
    client.nowPlayingArtist !== nextState.artist ||
    client.isPlaying !== nextState.isPlaying;
  client.nowPlayingTitle = nextState.title;
  client.nowPlayingArtist = nextState.artist;
  client.isPlaying = nextState.isPlaying;

  broadcastRoom(room, {
    type: 'STATE',
    state: nextState,
    serverTimeMs: serverNow
  }, client.id);
  if (!isHeartbeat || presenceChanged) {
    notifyWatchersOf(client, true);
  }
  return { room };
}

// ============================================================================
// HTTP + Long-Poll Bridge (for Desktop C++20 clients sharing rooms with Android WS)
// ============================================================================

function sendJsonHttp(res, status, obj) {
  if (res.writableEnded) return;
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff'
  });
  res.end(JSON.stringify(obj));
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let total = 0;
    const chunks = [];
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > MAX_HTTP_BODY_BYTES) {
        reject(new Error('Body too large'));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      try {
        const raw = Buffer.concat(chunks).toString('utf8').trim();
        resolve(raw ? JSON.parse(raw) : {});
      } catch {
        reject(new Error('Invalid JSON'));
      }
    });
    req.on('error', reject);
  });
}

function normalizeHttpPath(rawUrl) {
  try {
    const u = new URL(rawUrl, 'http://localhost');
    // Support both direct "/" and reverse-proxied "/velox-sync/..." prefix cleanly
    let p = u.pathname;
    if (p.startsWith('/velox-sync/')) p = p.slice('/velox-sync'.length);
    else if (p === '/velox-sync') p = '/';
    return { pathname: p, searchParams: u.searchParams };
  } catch {
    return { pathname: '/', searchParams: new URLSearchParams() };
  }
}

function renderJamInviteHtml(code, wsUrl) {
  const spaced = `${code.slice(0, 3)} ${code.slice(3)}`;
  const encServer = encodeURIComponent(wsUrl);
  const deepLink = `velox://jam?room=${code}&server=${encServer}`;
  const intentLink = `intent://jam?room=${code}&server=${encServer}#Intent;scheme=velox;package=com.velox.studio;end`;
  return `<!doctype html>
<html lang="tr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>VELOX Jam · ${spaced}</title>
<style>
  :root{color-scheme:dark}
  *{box-sizing:border-box;margin:0;padding:0;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif}
  body{min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0a0a0c;color:#f4f4f6;padding:24px}
  .card{width:100%;max-width:360px;background:#141418;border:1px solid rgba(255,255,255,.08);border-radius:24px;padding:28px 22px;text-align:center;box-shadow:0 24px 64px rgba(0,0,0,.55)}
  .badge{display:inline-block;font-size:11px;font-weight:700;letter-spacing:.12em;text-transform:uppercase;color:#ef253a;background:rgba(239,37,58,.14);padding:6px 12px;border-radius:999px;margin-bottom:16px}
  h1{font-size:20px;font-weight:700;margin-bottom:8px}
  p{font-size:13px;color:#9a9aa6;line-height:1.45;margin-bottom:20px}
  .code{font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:34px;font-weight:800;letter-spacing:6px;background:#0c0c10;border-radius:16px;padding:16px 12px;margin-bottom:18px;color:#fff}
  .btn{display:block;width:100%;padding:15px 16px;border-radius:14px;background:#ef253a;color:#fff;font-size:15px;font-weight:700;text-decoration:none;margin-bottom:10px}
  .btn2{display:block;width:100%;padding:12px 16px;border-radius:12px;background:#1e1e24;color:#d4d4dc;font-size:13px;font-weight:600;text-decoration:none}
</style>
</head>
<body>
  <div class="card">
    <div class="badge">VELOX JAM</div>
    <h1>Birlikte Dinleme Daveti</h1>
    <p>Aşağıdaki butona dokunduğunda VELOX otomatik açılır ve odaya anında bağlanırsın.</p>
    <div class="code">${spaced}</div>
    <a class="btn" id="openBtn" href="${intentLink}">VELOX ile Katıl</a>
    <a class="btn2" href="${deepLink}">Uygulamayı Aç</a>
  </div>
  <script>
    (function(){
      var ua = navigator.userAgent || "";
      var target = /Android/i.test(ua) ? "${intentLink}" : "${deepLink}";
      setTimeout(function(){ window.location.href = target; }, 120);
    })();
  </script>
</body>
</html>`;
}

const httpServer = http.createServer(async (req, res) => {
  const remoteIp = resolveRemoteIp(req);
  const { pathname, searchParams } = normalizeHttpPath(req.url || '/');

  if (pathname === '/health') {
    sendJsonHttp(res, 200, { status: 'ok' });
    return;
  }

  // Clickable 1-Tap Jam Invite Link bridge (zero secrets, zero room metadata leaked)
  const joinMatch = req.method === 'GET' ? pathname.match(/^\/join\/(\d{6})$/) : null;
  if (joinMatch) {
    if (!checkIpRateLimit(remoteIp)) {
      res.writeHead(429, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Too many requests\n');
      return;
    }
    const code = joinMatch[1];
    const rawHost = String(req.headers.host || '').trim();
    const safeHost = /^[a-zA-Z0-9._:\-]+$/.test(rawHost) ? rawHost : '';
    const peer = String(req.socket?.remoteAddress || '');
    const fwdProto = isLoopbackAddress(peer) ? String(req.headers['x-forwarded-proto'] || '').toLowerCase() : '';
    const wsScheme = fwdProto === 'https' ? 'wss' : 'ws';
    const hasPrefix = String(req.url || '').startsWith('/velox-sync/');
    const wsUrl = safeHost ? `${wsScheme}://${safeHost}${hasPrefix ? '/velox-sync' : ''}` : '';
    res.writeHead(200, {
      'Content-Type': 'text/html; charset=utf-8',
      'Cache-Control': 'no-store',
      'Referrer-Policy': 'no-referrer',
      'X-Content-Type-Options': 'nosniff',
      'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'"
    });
    res.end(renderJamInviteHtml(code, wsUrl));
    return;
  }

  // Only handle authenticated /api/* bridge routes; stealth 404 for scanners!
  if (!pathname.startsWith('/api/')) {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Not found\n');
    return;
  }

  if (isIpBanned(remoteIp)) {
    sendJsonHttp(res, 429, { error: 'Temporarily blocked' });
    return;
  }
  if (!checkIpRateLimit(remoteIp)) {
    sendJsonHttp(res, 429, { error: 'Rate limit exceeded' });
    return;
  }

  const providedKey = String(req.headers['x-velox-key'] || '');
  if (!verifyAccessKey(providedKey)) {
    recordBadAuth(remoteIp);
    sendJsonHttp(res, 401, { error: 'Unauthorized' });
    return;
  }

  if (req.method === 'GET' && pathname === '/api/ping') {
    sendJsonHttp(res, 200, { ok: true, serverTimeMs: nowMs() });
    return;
  }

  if (req.method === 'GET' && pathname === '/api/room/poll') {
    const code = String(searchParams.get('room') || '').replace(/\D/g, '').slice(0, 6);
    const clientId = String(searchParams.get('clientId') || '').slice(0, 32);
    const sinceSeq = parseInt(searchParams.get('since') || '0', 10) || 0;
    const room = rooms.get(code);
    if (!room) {
      sendJsonHttp(res, 404, { error: 'Room not found' });
      return;
    }
    const hc = httpClients.get(clientId);
    if (!hc || !room.members.has(clientId)) {
      sendJsonHttp(res, 410, { error: 'Session expired' });
      return;
    }
    hc.lastSeenMs = nowMs();

    if (room.seq > sinceSeq) {
      sendJsonHttp(res, 200, roomSnapshotPayload(room, clientId));
      return;
    }

    // Deduplicate any stale waiter from the same clientId before adding a new long-poll waiter
    for (const prev of Array.from(room.waiters)) {
      if (prev.clientId === clientId) {
        clearTimeout(prev.timer);
        room.waiters.delete(prev);
        try { if (!prev.res.writableEnded) prev.res.end(); } catch {}
      }
    }
    if (room.waiters.size >= MAX_ROOM_MEMBERS * 2) {
      sendJsonHttp(res, 429, { error: 'Too many poll waiters' });
      return;
    }

    // Hold open up to 18s and wake immediately when ANY member pushes state!
    const waiter = { res, clientId, timer: null };
    waiter.timer = setTimeout(() => {
      room.waiters.delete(waiter);
      sendJsonHttp(res, 200, roomSnapshotPayload(room, clientId));
    }, 18_000);
    room.waiters.add(waiter);
    req.on('close', () => {
      clearTimeout(waiter.timer);
      room.waiters.delete(waiter);
    });
    return;
  }

  if (req.method !== 'POST') {
    sendJsonHttp(res, 405, { error: 'Method not allowed' });
    return;
  }

  let body;
  try {
    body = await readJsonBody(req);
  } catch (err) {
    sendJsonHttp(res, 400, { error: err.message });
    return;
  }

  function getOrCreateHttpClient(requestedId, displayName) {
    const cleanId = String(requestedId || '').trim().slice(0, 24);
    if (cleanId && httpClients.has(cleanId)) {
      const existing = httpClients.get(cleanId);
      existing.lastSeenMs = nowMs();
      if (displayName) existing.name = String(displayName).trim().slice(0, 24) || existing.name;
      return { client: existing, created: false };
    }
    if (httpClients.size >= MAX_ONLINE_USERS + 4) {
      return { error: 'Server full' };
    }
    const c = {
      id: cleanId || ('pc_' + crypto.randomUUID().slice(0, 10)),
      veloxId: '',
      name: String(displayName || 'VELOX PC').trim().slice(0, 24) || 'VELOX PC',
      authenticated: true,
      roomCode: null,
      nowPlayingTitle: '',
      nowPlayingArtist: '',
      isPlaying: false,
      watchList: new Set(),
      remoteIp,
      ws: null,
      lastSeenMs: nowMs()
    };
    httpClients.set(c.id, c);
    return { client: c, created: true };
  }

  if (pathname === '/api/room/create') {
    const resC = getOrCreateHttpClient(body.clientId, body.displayName);
    if (resC.error) { sendJsonHttp(res, 503, { error: resC.error }); return; }
    const out = createRoomFor(resC.client, body.displayName, body.hostOnlyControl !== false);
    if (out.error) {
      if (resC.created) httpClients.delete(resC.client.id);
      sendJsonHttp(res, 400, { error: out.error });
      return;
    }
    sendJsonHttp(res, 200, roomSnapshotPayload(out.room, resC.client.id));
    return;
  }

  if (pathname === '/api/room/join') {
    const resC = getOrCreateHttpClient(body.clientId, body.displayName);
    if (resC.error) { sendJsonHttp(res, 503, { error: resC.error }); return; }
    const out = joinRoomFor(resC.client, body.roomCode, body.displayName);
    if (out.error) {
      if (resC.created) httpClients.delete(resC.client.id);
      const st = out.error === 'Room is full' ? 409 : 404;
      sendJsonHttp(res, st, { error: out.error });
      return;
    }
    sendJsonHttp(res, 200, roomSnapshotPayload(out.room, resC.client.id));
    return;
  }

  if (pathname === '/api/room/state') {
    const client = httpClients.get(String(body.clientId || ''));
    if (!client) { sendJsonHttp(res, 404, { error: 'Unknown session' }); return; }
    client.lastSeenMs = nowMs();
    const out = updateRoomStateFrom(client, body, Boolean(body.isHeartbeat));
    if (out.error) { sendJsonHttp(res, 400, { error: out.error }); return; }
    sendJsonHttp(res, 200, roomSnapshotPayload(out.room, client.id));
    return;
  }

  if (pathname === '/api/room/control') {
    const client = httpClients.get(String(body.clientId || ''));
    if (!client || !client.roomCode) { sendJsonHttp(res, 404, { error: 'Not in room' }); return; }
    const room = rooms.get(client.roomCode);
    if (!room || room.hostId !== client.id) { sendJsonHttp(res, 403, { error: 'Host only' }); return; }
    room.hostOnlyControl = Boolean(body.hostOnlyControl);
    broadcastRoom(room, {
      type: 'ROOM_MEMBERS',
      roomCode: room.code,
      hostId: room.hostId,
      hostOnlyControl: room.hostOnlyControl,
      members: memberList(room),
      serverTimeMs: nowMs()
    });
    sendJsonHttp(res, 200, roomSnapshotPayload(room, client.id));
    return;
  }

  if (pathname === '/api/room/leave') {
    const cid = String(body.clientId || '');
    const client = httpClients.get(cid);
    if (client) {
      leaveCurrentRoom(client, { explicit: true });
      httpClients.delete(cid);
    }
    sendJsonHttp(res, 200, { ok: true, serverTimeMs: nowMs() });
    return;
  }

  sendJsonHttp(res, 404, { error: 'Not found' });
});

// ============================================================================
// WebSocket Server (for Android TogetherSyncClient)
// ============================================================================

const wss = new WebSocketServer({
  server: httpServer,
  maxPayload: 256 * 1024 // 256 KiB cap (supports compact animated GIF/JPEG base64 avatars & batch queue)
});

wss.on('connection', (ws, req) => {
  const remoteIp = resolveRemoteIp(req);

  if (isIpBanned(remoteIp)) {
    ws.close(1008, 'Temporarily blocked');
    return;
  }
  if (!checkIpRateLimit(remoteIp)) {
    ws.close(1008, 'Rate limit exceeded');
    return;
  }
  if (wss.clients.size > MAX_ONLINE_USERS + 4) {
    ws.close(1013, 'Server full');
    return;
  }

  const client = {
    id: crypto.randomUUID().slice(0, 12),
    veloxId: '',
    name: 'Listener',
    bio: '',
    statusBadge: '',
    avatarRingHex: '',
    avatarB64: '',
    pinnedTrack: null,
    authenticated: false,
    roomCode: null,
    nowPlayingTitle: '',
    nowPlayingArtist: '',
    isPlaying: false,
    watchList: new Set(),
    remoteIp,
    ws,
    msgCount: 0,
    msgWindowStart: nowMs()
  };

  ws.isAlive = true;
  ws.on('pong', () => { ws.isAlive = true; });

  // Strict 5-second authentication deadline for unauthenticated sockets
  const authTimer = setTimeout(() => {
    if (!client.authenticated && ws.readyState === WebSocket.OPEN) {
      ws.close(1008, 'Auth timeout');
    }
  }, AUTH_TIMEOUT_MS);

  function authenticateClient(msg) {
    if (client.authenticated) return true;
    if (!verifyAccessKey(msg.accessKey)) {
      recordBadAuth(remoteIp);
      safeSend(ws, { type: 'ERROR', message: 'Invalid server ACCESS_KEY' });
      ws.close(1008, 'Unauthorized');
      return false;
    }
    client.authenticated = true;
    clearTimeout(authTimer);
    const vid = sanitizeVeloxId(msg.veloxId);
    if (vid) {
      const prev = onlineByVeloxId.get(vid);
      if (prev && prev.id !== client.id) {
        try { prev.ws.close(1000, 'Reconnected elsewhere'); } catch {}
      }
      client.veloxId = vid;
      onlineByVeloxId.set(vid, client);
    }
    const cleanName = String(msg.displayName || '').trim().slice(0, 24);
    if (cleanName) client.name = cleanName;
    if (typeof msg.bio === 'string') client.bio = msg.bio.trim().slice(0, 48);
    if (typeof msg.statusBadge === 'string') client.statusBadge = msg.statusBadge.trim().slice(0, 28);
    if (typeof msg.avatarRingHex === 'string') client.avatarRingHex = sanitizeHexColor(msg.avatarRingHex);
    if (typeof msg.avatarB64 === 'string') client.avatarB64 = sanitizeAvatarB64(msg.avatarB64);
    if (msg.pinnedTrack !== undefined) client.pinnedTrack = sanitizePinnedTrack(msg.pinnedTrack);
    if (Array.isArray(msg.friendIds)) {
      client.watchList.clear();
      for (const rawId of msg.friendIds.slice(0, 32)) {
        const cleanFid = sanitizeVeloxId(rawId);
        if (cleanFid && cleanFid !== client.veloxId) client.watchList.add(cleanFid);
      }
    }
    return true;
  }

  ws.on('message', (raw) => {
    ws.isAlive = true;
    // Per-socket flood guard (max 30 frames/sec)
    const now = nowMs();
    if (now - client.msgWindowStart >= 1000) {
      client.msgWindowStart = now;
      client.msgCount = 1;
    } else {
      client.msgCount += 1;
      if (client.msgCount > MAX_MSGS_PER_SEC_PER_SOCKET) {
        ws.close(1008, 'Message rate limit exceeded');
        return;
      }
    }

    let msg;
    try {
      msg = JSON.parse(raw.toString('utf8'));
    } catch {
      safeSend(ws, { type: 'ERROR', message: 'Invalid JSON frame' });
      return;
    }

    const type = String(msg.type || '');

    if (type === 'PING') {
      if (!client.authenticated) return;
      safeSend(ws, {
        type: 'PONG',
        t0: Number(msg.t0 || 0),
        serverTimeMs: nowMs()
      });
      return;
    }

    if (type === 'AUTH') {
      if (!authenticateClient(msg)) return;
      safeSend(ws, {
        type: 'AUTH_OK',
        clientId: client.id,
        veloxId: client.veloxId,
        serverTimeMs: nowMs()
      });
      sendWatchSnapshotTo(client);
      sendOnlineDirectoryTo(client);
      notifyWatchersOf(client, true);
      // Deliver any queued offline invite if the room is still active!
      if (client.veloxId && pendingInvitesByVeloxId.has(client.veloxId)) {
        const queued = pendingInvitesByVeloxId.get(client.veloxId);
        pendingInvitesByVeloxId.delete(client.veloxId);
        if (queued && nowMs() < queued.expiresAtMs && rooms.has(queued.roomCode)) {
          safeSend(ws, {
            type: 'ROOM_INVITE',
            fromName: queued.fromName,
            fromVeloxId: queued.fromVeloxId,
            fromStatusBadge: queued.fromStatusBadge || '',
            fromAvatarRingHex: queued.fromAvatarRingHex || '',
            roomCode: queued.roomCode,
            trackTitle: queued.trackTitle || '',
            serverTimeMs: nowMs()
          });
        }
      }
      return;
    }

    if (!client.authenticated) {
      if (type === 'CREATE_ROOM' || type === 'JOIN_ROOM' || type === 'REJOIN_ROOM') {
        if (!authenticateClient(msg)) return;
      } else {
        safeSend(ws, { type: 'ERROR', message: 'Authentication required' });
        ws.close(1008, 'Unauthorized');
        return;
      }
    }

    if (type === 'SET_FRIENDS') {
      client.watchList.clear();
      if (Array.isArray(msg.friendIds)) {
        for (const rawId of msg.friendIds.slice(0, 32)) {
          const cleanFid = sanitizeVeloxId(rawId);
          if (cleanFid && cleanFid !== client.veloxId) client.watchList.add(cleanFid);
        }
      }
      sendWatchSnapshotTo(client);
      return;
    }

    if (type === 'UPDATE_PROFILE') {
      const cleanName = String(msg.displayName || '').trim().slice(0, 24);
      if (cleanName) client.name = cleanName;
      if (typeof msg.bio === 'string') client.bio = msg.bio.trim().slice(0, 48);
      if (typeof msg.statusBadge === 'string') client.statusBadge = msg.statusBadge.trim().slice(0, 28);
      if (typeof msg.avatarRingHex === 'string') client.avatarRingHex = sanitizeHexColor(msg.avatarRingHex);
      if (typeof msg.avatarB64 === 'string') client.avatarB64 = sanitizeAvatarB64(msg.avatarB64);
      if (msg.pinnedTrack !== undefined) client.pinnedTrack = sanitizePinnedTrack(msg.pinnedTrack);
      notifyWatchersOf(client, true);
      if (client.roomCode && rooms.has(client.roomCode)) {
        const activeRoom = rooms.get(client.roomCode);
        broadcastRoom(activeRoom, {
          type: 'ROOM_MEMBERS',
          roomCode: activeRoom.code,
          hostId: activeRoom.hostId,
          hostOnlyControl: activeRoom.hostOnlyControl,
          members: memberList(activeRoom),
          serverTimeMs: nowMs()
        });
      }
      return;
    }

    if (type === 'UPDATE_PRESENCE') {
      const nextTitle = String(msg.trackTitle || '').slice(0, 120);
      const nextArtist = String(msg.trackArtist || '').slice(0, 80);
      const nextPlaying = Boolean(msg.isPlaying);
      if (client.nowPlayingTitle !== nextTitle || client.nowPlayingArtist !== nextArtist || client.isPlaying !== nextPlaying) {
        client.nowPlayingTitle = nextTitle;
        client.nowPlayingArtist = nextArtist;
        client.isPlaying = nextPlaying;
        notifyWatchersOf(client, true);
      }
      return;
    }

    if (type === 'CREATE_ROOM') {
      const out = createRoomFor(client, msg.displayName, msg.hostOnlyControl !== false);
      if (out.error) {
        safeSend(ws, { type: 'ERROR', message: out.error });
        return;
      }
      safeSend(ws, { type: 'ROOM_JOINED', ...roomSnapshotPayload(out.room, client.id) });
      return;
    }

    if (type === 'JOIN_ROOM') {
      const out = joinRoomFor(client, msg.roomCode, msg.displayName);
      if (out.error) {
        safeSend(ws, { type: 'ERROR', message: out.error });
        return;
      }
      safeSend(ws, { type: 'ROOM_JOINED', ...roomSnapshotPayload(out.room, client.id) });
      return;
    }

    if (type === 'REJOIN_ROOM') {
      const out = joinRoomFor(client, msg.roomCode, msg.displayName, {
        preferHost: Boolean(msg.preferHost),
        allowRecreate: Boolean(msg.preferHost),
        hostOnlyControl: msg.hostOnlyControl !== false
      });
      if (out.error) {
        safeSend(ws, { type: 'ERROR', message: out.error });
        return;
      }
      safeSend(ws, { type: 'ROOM_JOINED', ...roomSnapshotPayload(out.room, client.id), rejoined: true });
      return;
    }

    if (type === 'INVITE_FRIEND') {
      const targetVeloxId = sanitizeVeloxId(msg.targetVeloxId);
      if (!targetVeloxId) {
        safeSend(ws, { type: 'ERROR', message: 'Invalid friend code' });
        return;
      }
      const target = onlineByVeloxId.get(targetVeloxId) || null;
      let code = client.roomCode;
      if (!code || !rooms.has(code)) {
        const out = createRoomFor(client, client.name, msg.hostOnlyControl !== false);
        if (out.error) {
          safeSend(ws, { type: 'ERROR', message: out.error });
          return;
        }
        code = out.room.code;
        safeSend(ws, { type: 'ROOM_JOINED', ...roomSnapshotPayload(out.room, client.id) });
      }

      const invitePayload = {
        type: 'ROOM_INVITE',
        fromName: client.name,
        fromVeloxId: client.veloxId,
        fromStatusBadge: client.statusBadge || '',
        fromAvatarRingHex: client.avatarRingHex || '',
        roomCode: code,
        trackTitle: String(msg.trackTitle || client.nowPlayingTitle || '').slice(0, 120),
        serverTimeMs: nowMs()
      };

      if (target && target.ws && target.ws.readyState === WebSocket.OPEN) {
        safeSend(target.ws, invitePayload);
        safeSend(ws, {
          type: 'INVITE_SENT',
          toName: target.name,
          roomCode: code,
          offlineQueued: false,
          serverTimeMs: nowMs()
        });
      } else {
        // Queue invite for 15 minutes so friend gets it the instant they open VELOX!
        pendingInvitesByVeloxId.set(targetVeloxId, {
          ...invitePayload,
          expiresAtMs: nowMs() + 15 * 60 * 1000
        });
        safeSend(ws, {
          type: 'INVITE_SENT',
          toName: targetVeloxId,
          roomCode: code,
          offlineQueued: true,
          serverTimeMs: nowMs()
        });
      }
      return;
    }

    if (type === 'LEAVE_ROOM') {
      leaveCurrentRoom(client, { explicit: true });
      safeSend(ws, { type: 'ROOM_LEFT', serverTimeMs: nowMs() });
      return;
    }

    const room = client.roomCode ? rooms.get(client.roomCode) : null;
    if (!room) {
      safeSend(ws, { type: 'ERROR', message: 'Not in an active room' });
      return;
    }

    if (type === 'SET_CONTROL_MODE') {
      if (room.hostId !== client.id) return;
      room.hostOnlyControl = Boolean(msg.hostOnlyControl);
      broadcastRoom(room, {
        type: 'ROOM_MEMBERS',
        roomCode: room.code,
        hostId: room.hostId,
        hostOnlyControl: room.hostOnlyControl,
        members: memberList(room),
        serverTimeMs: nowMs()
      });
      return;
    }

    if (type === 'UPDATE_STATE' || type === 'HEARTBEAT') {
      updateRoomStateFrom(client, msg, type === 'HEARTBEAT');
      return;
    }

    if (type === 'REACTION') {
      const emoji = String(msg.emoji || '♥').slice(0, 4);
      room.lastReaction = `${emoji} ${client.name}`;
      broadcastRoom(room, {
        type: 'REACTION',
        emoji,
        from: client.name,
        serverTimeMs: nowMs()
      }, client.id);
      return;
    }

    if (type === 'CHAT') {
      const text = String(msg.text || '').replace(/\s+/g, ' ').trim().slice(0, 240);
      if (!text) return;
      const chatMsg = {
        id: crypto.randomUUID().slice(0, 10),
        senderId: client.id,
        senderName: client.name,
        text,
        timestampMs: nowMs()
      };
      if (!Array.isArray(room.chat)) room.chat = [];
      room.chat.push(chatMsg);
      if (room.chat.length > 40) room.chat.splice(0, room.chat.length - 40);
      broadcastRoom(room, {
        type: 'CHAT',
        message: chatMsg,
        serverTimeMs: nowMs()
      });
      return;
    }

    if (type === 'QUEUE_ADD') {
      const item = sanitizeQueueItem(msg.item, client.id, client.name);
      if (!item) return;
      if (!Array.isArray(room.queue)) room.queue = [];
      const existingIdx = room.queue.findIndex(q => q.videoId === item.videoId);
      if (existingIdx >= 0) room.queue.splice(existingIdx, 1);
      if (msg.playNext) room.queue.unshift(item);
      else room.queue.push(item);
      if (room.queue.length > 50) room.queue.length = 50;
      broadcastRoom(room, {
        type: 'ROOM_QUEUE',
        queue: room.queue,
        serverTimeMs: nowMs()
      });
      return;
    }

    if (type === 'QUEUE_ADD_BATCH') {
      const rawItems = Array.isArray(msg.items) ? msg.items.slice(0, 40) : [];
      if (!Array.isArray(room.queue)) room.queue = [];
      let added = 0;
      for (const r of rawItems) {
        if (room.queue.length >= 50) break;
        const item = sanitizeQueueItem(r, client.id, client.name);
        if (!item) continue;
        if (!room.queue.some(q => q.videoId === item.videoId)) {
          room.queue.push(item);
          added++;
        }
      }
      if (added > 0) {
        broadcastRoom(room, {
          type: 'ROOM_QUEUE',
          queue: room.queue,
          serverTimeMs: nowMs()
        });
      }
      return;
    }

    if (type === 'QUEUE_REMOVE') {
      const vid = String(msg.videoId || '').trim();
      if (!vid || !Array.isArray(room.queue)) return;
      const before = room.queue.length;
      room.queue = room.queue.filter(q => q.videoId !== vid);
      if (room.queue.length !== before) {
        broadcastRoom(room, {
          type: 'ROOM_QUEUE',
          queue: room.queue,
          serverTimeMs: nowMs()
        });
      }
      return;
    }

    if (type === 'QUEUE_CLEAR') {
      if (room.hostOnlyControl && room.hostId !== client.id) return;
      room.queue = [];
      broadcastRoom(room, {
        type: 'ROOM_QUEUE',
        queue: room.queue,
        serverTimeMs: nowMs()
      });
    }
  });

  let cleanedUp = false;
  function cleanup() {
    if (cleanedUp) return;
    cleanedUp = true;
    clearTimeout(authTimer);
    leaveCurrentRoom(client, { explicit: false });
    if (client.veloxId && onlineByVeloxId.get(client.veloxId)?.id === client.id) {
      onlineByVeloxId.delete(client.veloxId);
      notifyWatchersOf(client, false);
    }
  }

  ws.on('close', cleanup);
  ws.on('error', cleanup);
});

// Periodic keepalive + zombie-socket reaper + grace-aware room & security sweeps
const sweepInterval = setInterval(() => {
  const now = nowMs();
  for (const ws of wss.clients) {
    if (ws.readyState !== WebSocket.OPEN) continue;
    if (ws.isAlive === false) {
      try { ws.terminate(); } catch {}
      continue;
    }
    ws.isAlive = false;
    try { ws.ping(); } catch {}
  }
  for (const [ip, rec] of ipHits.entries()) {
    if (now - rec.windowStart > 120_000) ipHits.delete(ip);
  }
  for (const [ip, rec] of ipBans.entries()) {
    const banExpired = rec.bannedUntil && now >= rec.bannedUntil;
    const staleStrike = !rec.bannedUntil && rec.lastFailMs && (now - rec.lastFailMs > BAN_DURATION_MS);
    if (banExpired || staleStrike) ipBans.delete(ip);
  }
  for (const [cid, hc] of httpClients.entries()) {
    if (now - hc.lastSeenMs > HTTP_CLIENT_TTL_MS) {
      leaveCurrentRoom(hc, { explicit: false });
      httpClients.delete(cid);
    }
  }
  for (const [code, room] of rooms.entries()) {
    // Promote a waiting member if host didn't return within 30s
    if (!room.hostId && room.members.size > 0 && room.hostDisconnectedAtMs &&
        (now - room.hostDisconnectedAtMs >= HOST_RECLAIM_GRACE_MS)) {
      const nextHost = room.members.values().next().value;
      room.hostId = nextHost.id;
      room.originalHostVeloxId = nextHost.veloxId || '';
      room.hostDisconnectedAtMs = 0;
      broadcastRoom(room, {
        type: 'ROOM_MEMBERS',
        roomCode: room.code,
        hostId: room.hostId,
        hostOnlyControl: room.hostOnlyControl,
        members: memberList(room),
        serverTimeMs: now
      });
    }
    const emptyExpired = room.members.size === 0 &&
      (!room.emptySinceMs || (now - room.emptySinceMs >= ROOM_EMPTY_GRACE_MS));
    if (emptyExpired || now - room.updatedAt > ROOM_IDLE_TTL_MS) {
      wakeHttpWaiters(room);
      rooms.delete(code);
    }
  }
}, 15_000);

wss.on('close', () => clearInterval(sweepInterval));

httpServer.keepAliveTimeout = 65_000;
httpServer.headersTimeout = 66_000;

httpServer.listen(PORT, HOST, () => {
  const mode = ALLOW_PUBLIC_OPEN ? 'LOCAL-OPEN' : 'PRIVATE FAIL-CLOSED (ACCESS_KEY enforced)';
  console.log(`VELOX Together + Friends Relay v3.6.0 listening on http://${HOST}:${PORT} [${mode}, maxRooms=${MAX_ROOMS}, maxUsers=${MAX_ONLINE_USERS}, grace=${ROOM_EMPTY_GRACE_MS / 1000}s]`);
});
