'use strict';

const http = require('http');
const crypto = require('crypto');
const { WebSocketServer, WebSocket } = require('ws');

const PORT = parseInt(process.env.PORT || '8765', 10);
const HOST = process.env.HOST || '0.0.0.0';
const ACCESS_KEY = String(process.env.ACCESS_KEY || '').trim();
const ALLOW_PUBLIC_OPEN = String(process.env.ALLOW_PUBLIC_OPEN || '').toLowerCase() === 'true';
const MAX_ROOMS = parseInt(process.env.MAX_ROOMS || '4', 10);
const MAX_ROOM_MEMBERS = 8;
const MAX_ONLINE_USERS = parseInt(process.env.MAX_ONLINE_USERS || '16', 10);
const AUTH_TIMEOUT_MS = 5000;
const MAX_CONN_PER_MIN_PER_IP = 30;
const MAX_BAD_AUTH_PER_IP = 5;
const BAN_DURATION_MS = 15 * 60 * 1000; // 15-minute brute-force IP lockout

// Fail-closed startup guard: refuse accidental open deployment without strong ACCESS_KEY
if (!ALLOW_PUBLIC_OPEN && ACCESS_KEY.length < 12) {
  console.error('[FATAL] ACCESS_KEY must be set and at least 12 characters long!');
  console.error('        Example: ACCESS_KEY="$(openssl rand -hex 16)" node server.js');
  console.error('        (Set ALLOW_PUBLIC_OPEN=true only for isolated local LAN/Tailscale tests.)');
  process.exit(1);
}

const VELOX_ID_RE = /^VLX-[A-Z0-9]{4,8}$/;

// Ephemeral in-memory state ONLY — ZERO disk writes, ZERO media files, ZERO DB.
const rooms = new Map();        // roomCode -> { code, hostId, hostOnlyControl, members: Map<clientId, client>, state }
const onlineByVeloxId = new Map(); // veloxId -> client
const ipHits = new Map();       // ip -> { count, windowStart }
const ipBans = new Map();       // ip -> { fails, bannedUntil }

function nowMs() {
  return Date.now();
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
  const rec = ipBans.get(ip) || { fails: 0, bannedUntil: 0 };
  rec.fails += 1;
  if (rec.fails >= MAX_BAD_AUTH_PER_IP) {
    rec.bannedUntil = nowMs() + BAN_DURATION_MS;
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
  if (ws.readyState === WebSocket.OPEN) {
    try {
      ws.send(JSON.stringify(obj));
    } catch (err) {
      console.error('[send-error]', err.message);
    }
  }
}

function broadcastRoom(room, obj, excludeClientId = null) {
  for (const [cid, member] of room.members.entries()) {
    if (excludeClientId && cid === excludeClientId) continue;
    safeSend(member.ws, obj);
  }
}

function memberList(room) {
  const list = [];
  for (const m of room.members.values()) {
    list.push({
      id: m.id,
      veloxId: m.veloxId,
      name: m.name,
      isHost: m.id === room.hostId
    });
  }
  return list;
}

function presencePayloadFor(c) {
  return {
    veloxId: c.veloxId,
    name: c.name,
    online: true,
    roomCode: c.roomCode || '',
    trackTitle: c.nowPlayingTitle || '',
    trackArtist: c.nowPlayingArtist || '',
    isPlaying: Boolean(c.isPlaying)
  };
}

/**
 * Only pushes presence updates to authenticated clients who explicitly track this veloxId
 * in their local friend watch list (least-privilege privacy).
 */
function notifyWatchersOf(targetClient, isOnline) {
  if (!targetClient.veloxId) return;
  const payload = isOnline
    ? presencePayloadFor(targetClient)
    : {
        veloxId: targetClient.veloxId,
        name: targetClient.name,
        online: false,
        roomCode: '',
        trackTitle: '',
        trackArtist: '',
        isPlaying: false
      };

  for (const other of onlineByVeloxId.values()) {
    if (other.id === targetClient.id) continue;
    if (other.watchList.has(targetClient.veloxId)) {
      safeSend(other.ws, {
        type: 'FRIEND_PRESENCE',
        friend: payload,
        serverTimeMs: nowMs()
      });
    }
  }
}

function sendWatchSnapshotTo(client) {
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

function leaveCurrentRoom(client) {
  const code = client.roomCode;
  if (!code) return;
  const room = rooms.get(code);
  client.roomCode = null;
  if (!room) {
    notifyWatchersOf(client, true);
    return;
  }

  room.members.delete(client.id);
  if (room.members.size === 0) {
    rooms.delete(code);
  } else {
    if (room.hostId === client.id) {
      const nextHost = room.members.values().next().value;
      room.hostId = nextHost.id;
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

const httpServer = http.createServer((req, res) => {
  if (req.url === '/health') {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ status: 'ok' }));
    return;
  }
  // Stealth 404 for scanners/browsers
  res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
  res.end('Not found\n');
});

const wss = new WebSocketServer({
  server: httpServer,
  maxPayload: 8 * 1024 // 8 KiB strict cap
});

wss.on('connection', (ws, req) => {
  const remoteIp = String(req.headers['x-forwarded-for'] || req.socket.remoteAddress || 'unknown')
    .split(',')[0]
    .trim();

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
    authenticated: false,
    roomCode: null,
    nowPlayingTitle: '',
    nowPlayingArtist: '',
    isPlaying: false,
    watchList: new Set(),
    remoteIp,
    ws
  };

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
      // Replace stale socket if same device reconnected
      const prev = onlineByVeloxId.get(vid);
      if (prev && prev.id !== client.id) {
        try { prev.ws.close(1000, 'Reconnected elsewhere'); } catch {}
      }
      client.veloxId = vid;
      onlineByVeloxId.set(vid, client);
    }
    const cleanName = String(msg.displayName || '').trim().slice(0, 24);
    if (cleanName) client.name = cleanName;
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
    let msg;
    try {
      msg = JSON.parse(raw.toString('utf8'));
    } catch {
      safeSend(ws, { type: 'ERROR', message: 'Invalid JSON frame' });
      return;
    }

    const type = String(msg.type || '');

    // Allow NTP PING only after auth OR during initial handshake
    if (type === 'PING') {
      if (!client.authenticated) return;
      safeSend(ws, {
        type: 'PONG',
        t0: Number(msg.t0 || 0),
        serverTimeMs: nowMs()
      });
      return;
    }

    // 1. Explicit AUTH / Online Presence Registration
    if (type === 'AUTH') {
      if (!authenticateClient(msg)) return;
      safeSend(ws, {
        type: 'AUTH_OK',
        clientId: client.id,
        veloxId: client.veloxId,
        serverTimeMs: nowMs()
      });
      sendWatchSnapshotTo(client);
      notifyWatchersOf(client, true);
      return;
    }

    // All other commands require authenticated session (allow inline auth on CREATE_ROOM/JOIN_ROOM for backward compat)
    if (!client.authenticated) {
      if (type === 'CREATE_ROOM' || type === 'JOIN_ROOM') {
        if (!authenticateClient(msg)) return;
      } else {
        safeSend(ws, { type: 'ERROR', message: 'Authentication required' });
        ws.close(1008, 'Unauthorized');
        return;
      }
    }

    // 2. Update watched friends list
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

    // 3. Update live "Now Playing" presence for friends
    if (type === 'UPDATE_PRESENCE') {
      client.nowPlayingTitle = String(msg.trackTitle || '').slice(0, 120);
      client.nowPlayingArtist = String(msg.trackArtist || '').slice(0, 80);
      client.isPlaying = Boolean(msg.isPlaying);
      notifyWatchersOf(client, true);
      return;
    }

    // 4. Create 6-digit sync room
    if (type === 'CREATE_ROOM') {
      if (rooms.size >= MAX_ROOMS && !client.roomCode) {
        safeSend(ws, { type: 'ERROR', message: 'Server room capacity reached' });
        return;
      }
      leaveCurrentRoom(client);
      const name = String(msg.displayName || client.name || 'Host').trim().slice(0, 24) || 'Host';
      client.name = name;
      const code = generateRoomCode();
      const room = {
        code,
        hostId: client.id,
        hostOnlyControl: msg.hostOnlyControl !== false,
        members: new Map([[client.id, client]]),
        state: null
      };
      rooms.set(code, room);
      client.roomCode = code;

      safeSend(ws, {
        type: 'ROOM_JOINED',
        roomCode: code,
        clientId: client.id,
        hostId: room.hostId,
        hostOnlyControl: room.hostOnlyControl,
        members: memberList(room),
        state: room.state,
        serverTimeMs: nowMs()
      });
      notifyWatchersOf(client, true);
      return;
    }

    // 5. Join room by 6-digit code
    if (type === 'JOIN_ROOM') {
      leaveCurrentRoom(client);
      const code = String(msg.roomCode || '').replace(/\D/g, '').slice(0, 6);
      const room = rooms.get(code);
      if (!room) {
        safeSend(ws, { type: 'ERROR', message: `Room ${code || '?'} not found` });
        return;
      }
      if (room.members.size >= MAX_ROOM_MEMBERS) {
        safeSend(ws, { type: 'ERROR', message: 'Room is full' });
        return;
      }
      const name = String(msg.displayName || client.name || 'Guest').trim().slice(0, 24) || 'Guest';
      client.name = name;
      room.members.set(client.id, client);
      client.roomCode = code;

      safeSend(ws, {
        type: 'ROOM_JOINED',
        roomCode: code,
        clientId: client.id,
        hostId: room.hostId,
        hostOnlyControl: room.hostOnlyControl,
        members: memberList(room),
        state: room.state,
        serverTimeMs: nowMs()
      });
      broadcastRoom(room, {
        type: 'ROOM_MEMBERS',
        roomCode: code,
        hostId: room.hostId,
        hostOnlyControl: room.hostOnlyControl,
        members: memberList(room),
        serverTimeMs: nowMs()
      }, client.id);
      notifyWatchersOf(client, true);
      return;
    }

    // 6. One-Tap Invite an online friend directly into your room (auto-creates room if needed!)
    if (type === 'INVITE_FRIEND') {
      const targetVeloxId = sanitizeVeloxId(msg.targetVeloxId);
      const target = targetVeloxId ? onlineByVeloxId.get(targetVeloxId) : null;
      if (!target) {
        safeSend(ws, { type: 'ERROR', message: 'Friend is currently offline' });
        return;
      }
      let code = client.roomCode;
      if (!code || !rooms.has(code)) {
        if (rooms.size >= MAX_ROOMS) {
          safeSend(ws, { type: 'ERROR', message: 'Server room capacity reached' });
          return;
        }
        code = generateRoomCode();
        const room = {
          code,
          hostId: client.id,
          hostOnlyControl: msg.hostOnlyControl !== false,
          members: new Map([[client.id, client]]),
          state: null
        };
        rooms.set(code, room);
        client.roomCode = code;
        safeSend(ws, {
          type: 'ROOM_JOINED',
          roomCode: code,
          clientId: client.id,
          hostId: room.hostId,
          hostOnlyControl: room.hostOnlyControl,
          members: memberList(room),
          state: room.state,
          serverTimeMs: nowMs()
        });
        notifyWatchersOf(client, true);
      }

      safeSend(target.ws, {
        type: 'ROOM_INVITE',
        fromName: client.name,
        fromVeloxId: client.veloxId,
        roomCode: code,
        trackTitle: String(msg.trackTitle || client.nowPlayingTitle || '').slice(0, 120),
        serverTimeMs: nowMs()
      });
      safeSend(ws, {
        type: 'INVITE_SENT',
        toName: target.name,
        roomCode: code,
        serverTimeMs: nowMs()
      });
      return;
    }

    if (type === 'LEAVE_ROOM') {
      leaveCurrentRoom(client);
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
      if (room.hostOnlyControl && room.hostId !== client.id) return;
      const serverNow = nowMs();
      const nextState = {
        videoId: String(msg.videoId || ''),
        title: String(msg.title || '').slice(0, 180),
        artist: String(msg.artist || '').slice(0, 120),
        durationSeconds: Number(msg.durationSeconds || 0),
        thumbnailUrl: String(msg.thumbnailUrl || '').slice(0, 260),
        isPlaying: Boolean(msg.isPlaying),
        positionMs: Math.max(0, Number(msg.positionMs || 0)),
        updatedAtServerTimeMs: serverNow,
        senderId: client.id,
        senderName: client.name,
        isHeartbeat: type === 'HEARTBEAT'
      };
      if (!nextState.videoId) return;
      room.state = nextState;
      client.nowPlayingTitle = nextState.title;
      client.nowPlayingArtist = nextState.artist;
      client.isPlaying = nextState.isPlaying;

      broadcastRoom(room, {
        type: 'STATE',
        state: nextState,
        serverTimeMs: serverNow
      }, client.id);
      if (type === 'UPDATE_STATE') {
        notifyWatchersOf(client, true);
      }
      return;
    }

    if (type === 'REACTION') {
      broadcastRoom(room, {
        type: 'REACTION',
        emoji: String(msg.emoji || '♥').slice(0, 4),
        from: client.name,
        serverTimeMs: nowMs()
      }, client.id);
    }
  });

  function cleanup() {
    clearTimeout(authTimer);
    leaveCurrentRoom(client);
    if (client.veloxId && onlineByVeloxId.get(client.veloxId)?.id === client.id) {
      onlineByVeloxId.delete(client.veloxId);
      notifyWatchersOf(client, false);
    }
  }

  ws.on('close', cleanup);
  ws.on('error', cleanup);
});

const heartbeatInterval = setInterval(() => {
  for (const ws of wss.clients) {
    if (ws.readyState !== WebSocket.OPEN) continue;
    ws.ping();
  }
}, 25000);

wss.on('close', () => clearInterval(heartbeatInterval));

httpServer.listen(PORT, HOST, () => {
  const mode = ALLOW_PUBLIC_OPEN ? 'LOCAL-OPEN' : 'PRIVATE FAIL-CLOSED (ACCESS_KEY enforced)';
  console.log(`VELOX Together + Friends Relay v3.1.0 listening on ws://${HOST}:${PORT} [${mode}, maxRooms=${MAX_ROOMS}, maxUsers=${MAX_ONLINE_USERS}]`);
});
