'use strict';

const http = require('http');
const crypto = require('crypto');
const { WebSocketServer, WebSocket } = require('ws');

const PORT = parseInt(process.env.PORT || '8765', 10);
const HOST = process.env.HOST || '0.0.0.0';
const ACCESS_KEY = String(process.env.ACCESS_KEY || '').trim();
const MAX_ROOMS = parseInt(process.env.MAX_ROOMS || '4', 10);
const MAX_ROOM_MEMBERS = 8;
const MAX_CONN_PER_MIN_PER_IP = 30;

// In-memory rooms & lightweight IP rate-limit — ZERO disk usage, ZERO media files.
const rooms = new Map();
const ipHits = new Map(); // ip -> { count, windowStart }

function verifyAccessKey(provided) {
  if (!ACCESS_KEY) return true; // Open only if operator explicitly leaves ACCESS_KEY unset
  const a = Buffer.from(ACCESS_KEY, 'utf8');
  const b = Buffer.from(String(provided || '').trim(), 'utf8');
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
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

function nowMs() {
  return Date.now();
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
      name: m.name,
      isHost: m.id === room.hostId
    });
  }
  return list;
}

function leaveCurrentRoom(client) {
  const code = client.roomCode;
  if (!code) return;
  const room = rooms.get(code);
  client.roomCode = null;
  if (!room) return;

  room.members.delete(client.id);
  if (room.members.size === 0) {
    rooms.delete(code);
    console.log(`[room] closed empty room ${code} (active rooms: ${rooms.size})`);
    return;
  }

  // Promote next member if Host disconnected
  if (room.hostId === client.id) {
    const nextHost = room.members.values().next().value;
    room.hostId = nextHost.id;
    console.log(`[room] host migrated in ${code} -> ${nextHost.name}`);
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

const httpServer = http.createServer((req, res) => {
  if (req.url === '/health') {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ status: 'ok' }));
    return;
  }
  res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
  res.end('Not found\n');
});

const wss = new WebSocketServer({
  server: httpServer,
  maxPayload: 16 * 1024 // 16 KiB cap (control frames are ~150 bytes)
});

wss.on('connection', (ws, req) => {
  const remoteIp = String(req.headers['x-forwarded-for'] || req.socket.remoteAddress || 'unknown').split(',')[0].trim();
  if (!checkIpRateLimit(remoteIp)) {
    ws.close(1008, 'Rate limit exceeded');
    return;
  }

  const client = {
    id: crypto.randomUUID().slice(0, 12),
    name: 'Listener',
    roomCode: null,
    ws,
    isAlive: true
  };

  ws.on('pong', () => {
    client.isAlive = true;
  });

  ws.on('message', (raw) => {
    let msg;
    try {
      msg = JSON.parse(raw.toString('utf8'));
    } catch {
      safeSend(ws, { type: 'ERROR', message: 'Invalid JSON frame' });
      return;
    }

    const type = String(msg.type || '');

    // 1. NTP-style low-latency clock offset measurement
    if (type === 'PING') {
      safeSend(ws, {
        type: 'PONG',
        t0: Number(msg.t0 || 0),
        serverTimeMs: nowMs()
      });
      return;
    }

    // 2. Create a new 6-digit sync room (requires ACCESS_KEY if configured)
    if (type === 'CREATE_ROOM') {
      if (!verifyAccessKey(msg.accessKey)) {
        safeSend(ws, { type: 'ERROR', message: 'Invalid server access key' });
        ws.close(1008, 'Unauthorized');
        return;
      }
      if (rooms.size >= MAX_ROOMS) {
        safeSend(ws, { type: 'ERROR', message: 'Server room capacity reached' });
        return;
      }
      leaveCurrentRoom(client);
      const name = String(msg.displayName || 'Host').trim().slice(0, 24) || 'Host';
      client.name = name;
      const code = generateRoomCode();
      const room = {
        code,
        hostId: client.id,
        hostOnlyControl: msg.hostOnlyControl !== false,
        members: new Map([[client.id, { ws, id: client.id, name }]]),
        state: null
      };
      rooms.set(code, room);
      client.roomCode = code;

      console.log(`[room] created ${code} by ${name} (active rooms: ${rooms.size})`);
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
      return;
    }

    // 3. Join existing room by 6-digit code (requires ACCESS_KEY if configured)
    if (type === 'JOIN_ROOM') {
      if (!verifyAccessKey(msg.accessKey)) {
        safeSend(ws, { type: 'ERROR', message: 'Invalid server access key' });
        ws.close(1008, 'Unauthorized');
        return;
      }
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
      const name = String(msg.displayName || 'Guest').trim().slice(0, 24) || 'Guest';
      client.name = name;
      room.members.set(client.id, { ws, id: client.id, name });
      client.roomCode = code;

      console.log(`[room] ${name} joined ${code} (members: ${room.members.size})`);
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

    // 4. Host switches between Host-Only and Shared Control
    if (type === 'SET_CONTROL_MODE') {
      if (room.hostId !== client.id) {
        safeSend(ws, { type: 'ERROR', message: 'Only room host can change control mode' });
        return;
      }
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

    // 5. Playback state sync (track change, play/pause, seek, or 3s heartbeat)
    if (type === 'UPDATE_STATE' || type === 'HEARTBEAT') {
      if (room.hostOnlyControl && room.hostId !== client.id) {
        return; // Silently ignore unauthorized control in Host-Only mode
      }
      const serverNow = nowMs();
      const isHeartbeat = type === 'HEARTBEAT';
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
        isHeartbeat
      };
      if (!nextState.videoId) return;
      room.state = nextState;

      broadcastRoom(room, {
        type: 'STATE',
        state: nextState,
        serverTimeMs: serverNow
      }, client.id);
      return;
    }

    // 6. Lightweight live reaction pulse (e.g., heart tap while listening together)
    if (type === 'REACTION') {
      broadcastRoom(room, {
        type: 'REACTION',
        emoji: String(msg.emoji || '♥').slice(0, 4),
        from: client.name,
        serverTimeMs: nowMs()
      }, client.id);
    }
  });

  ws.on('close', () => {
    leaveCurrentRoom(client);
  });

  ws.on('error', () => {
    leaveCurrentRoom(client);
  });
});

// Keepalive sweep every 25s to clean zombie mobile sockets after tunnel/network drops
const heartbeatInterval = setInterval(() => {
  for (const ws of wss.clients) {
    if (ws.readyState !== WebSocket.OPEN) continue;
    ws.ping();
  }
}, 25000);

wss.on('close', () => clearInterval(heartbeatInterval));

httpServer.listen(PORT, HOST, () => {
  const lockMode = ACCESS_KEY ? 'PRIVATE (ACCESS_KEY required)' : 'OPEN (set ACCESS_KEY to lock!)';
  console.log(`VELOX Together Sync Relay v3.0.1 listening on ws://${HOST}:${PORT} [${lockMode}, maxRooms=${MAX_ROOMS}]`);
});
