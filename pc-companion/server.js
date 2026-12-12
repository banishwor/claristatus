import express from 'express';
import cors from 'cors';
import makeWASocket, {
    useMultiFileAuthState,
    DisconnectReason,
    fetchLatestBaileysVersion
} from '@whiskeysockets/baileys';
import qrcodeTerminal from 'qrcode-terminal';
import QRCode from 'qrcode';
import pino from 'pino';
import fs from 'fs';
import crypto from 'crypto';
import path from 'path';
import os from 'os';
import { fileURLToPath } from 'url';
import { startDiscoveryService } from './discovery.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const PORT = process.env.PORT ? parseInt(process.env.PORT) : 3000;
// Bind address: own-PC LAN mode listens on all interfaces so the phone can
// reach it. Hosted mode should sit behind a tunnel/reverse proxy on the same
// machine, so it binds loopback only (BIND=127.0.0.1) and is never directly
// exposed.
const BIND = process.env.BIND || '0.0.0.0';
// Hosted mode (companion running on a server, not the user's PC): pairing
// token auth is mandatory and LAN discovery is off. Enabled by HOSTED=1 or
// by setting PAIRING_TOKEN. Own-PC mode without a token keeps the old
// unauthenticated LAN behaviour for compatibility — acceptable only on a
// trusted home network; setting PAIRING_TOKEN turns auth on there too.
const PAIRING_TOKEN = process.env.PAIRING_TOKEN || '';
const HOSTED = process.env.HOSTED === '1' || PAIRING_TOKEN.length > 0;
if (HOSTED && !PAIRING_TOKEN) {
    console.error('[Companion] HOSTED=1 requires PAIRING_TOKEN. Refusing to start unauthenticated.');
    process.exit(1);
}

function tokenMatches(provided) {
    if (!PAIRING_TOKEN || !provided) return false;
    const a = Buffer.from(String(provided));
    const b = Buffer.from(PAIRING_TOKEN);
    return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function requirePairingToken(req, res, next) {
    if (!PAIRING_TOKEN) return next();
    const bearer = (req.headers.authorization || '').replace(/^Bearer\s+/i, '');
    if (tokenMatches(req.headers['x-pairing-token']) || tokenMatches(bearer)) return next();
    return res.status(401).json({ error: 'Pairing token required or incorrect.' });
}

const USER_DATA_DIR = process.env.APPDATA 
    ? path.join(process.env.APPDATA, 'ClariStatusCompanion') 
    : path.resolve(__dirname, '.claristatus_data');

if (!fs.existsSync(USER_DATA_DIR)) {
    try { fs.mkdirSync(USER_DATA_DIR, { recursive: true }); } catch (_) {}
}

// Migrate existing auth_info if present
const localAuth = path.resolve(__dirname, 'auth_info');
const AUTH_DIR = path.join(USER_DATA_DIR, 'auth_info');
if (fs.existsSync(localAuth) && !fs.existsSync(AUTH_DIR)) {
    try { fs.cpSync(localAuth, AUTH_DIR, { recursive: true }); } catch (_) {}
}

const CONFIG_FILE = path.join(USER_DATA_DIR, 'config.json');

let config = { phone: '' };
if (fs.existsSync(CONFIG_FILE)) {
    try {
        config = JSON.parse(fs.readFileSync(CONFIG_FILE, 'utf-8'));
    } catch (_) {}
}

let sock = null;
let isConnected = false;
let currentQRDataUrl = null;
let currentRawQR = null;

// --- Single-socket guard (fix for reconnect conflicts, audit C2) ---
// Baileys treats two live sockets on one auth dir as a conflict ("replaced"),
// which caused connect/kick loops and intermittent /send-hd 503s. These
// guards guarantee at most one socket exists at a time:
//  * clientGeneration: bumped on every (re)start request; a start that was
//    superseded while awaiting auth/version aborts before creating a socket,
//    and event handlers from a superseded socket are ignored.
//  * clientStarting / startQueued: serialises overlapping start requests so
//    a second start can never run while one is in flight.
//  * reconnectTimer: a single pending reconnect timer; scheduling a new one
//    cancels the old one, so close events can never stack up reconnects.
let clientGeneration = 0;
let clientStarting = false;
let startQueued = false;
let reconnectTimer = null;
let reconnectAttempts = 0;
const RECONNECT_BASE_MS = 3000;
const RECONNECT_MAX_MS = 30000;

/** End the current socket (if any) and detach its handlers. Safe to call repeatedly. */
function endCurrentSocket() {
    if (!sock) return;
    const old = sock;
    sock = null;
    try { old.ev.removeAllListeners('connection.update'); } catch (_) {}
    try { old.ev.removeAllListeners('creds.update'); } catch (_) {}
    try { old.end(undefined); } catch (_) {}
}

/** Schedule a (re)start, replacing any pending one. Delay backs off with each attempt. */
function scheduleReconnect(delayMs) {
    if (reconnectTimer) {
        clearTimeout(reconnectTimer);
        reconnectTimer = null;
    }
    reconnectTimer = setTimeout(() => {
        reconnectTimer = null;
        startWhatsAppClient();
    }, delayMs);
}

function nextReconnectDelay() {
    const delay = Math.min(RECONNECT_MAX_MS, RECONNECT_BASE_MS * Math.pow(2, reconnectAttempts));
    reconnectAttempts += 1;
    return delay;
}

let eventListeners = {
    onQr: () => {},
    onConnectionChange: () => {},
    onUploadEvent: () => {}
};

// --- /send-hd send jobs (fix for false timeouts, audit C1) ---
// The phone's read timeout is 60 s, but the WhatsApp CDN upload can take
// longer on a slow uplink. /send-hd therefore answers 202 Accepted as soon
// as the video is fully received, and the WhatsApp send continues in the
// background. The phone polls GET /send-status/:jobId for the final outcome
// ('uploading' | 'delivered' | 'failed'). Jobs live in memory only and are
// pruned (max 50 kept, older than 1 h dropped).
const sendJobs = new Map();
const SEND_JOB_MAX = 50;
const SEND_JOB_TTL_MS = 60 * 60 * 1000;
// A background send that never settles (e.g. the WhatsApp socket died
// mid-upload) must not leave the job 'uploading' forever: after this long
// the job is marked 'failed'. 10 min is deliberately longer than the
// phone's ~5 min poll window, so a genuinely slow upload the phone already
// stopped watching can still land as 'delivered'.
const SEND_JOB_SETTLE_TIMEOUT_MS = 10 * 60 * 1000;

function trackSendJob(job) {
    const now = Date.now();
    for (const [id, existing] of sendJobs) {
        if (now - existing.createdAt > SEND_JOB_TTL_MS) sendJobs.delete(id);
    }
    while (sendJobs.size >= SEND_JOB_MAX) {
        sendJobs.delete(sendJobs.keys().next().value);
    }
    sendJobs.set(job.jobId, job);
}

function publicSendJob(job) {
    return {
        jobId: job.jobId,
        status: job.status,
        targetPhone: job.targetPhone,
        sizeMb: job.sizeMb,
        ...(job.message ? { message: job.message } : {}),
        ...(job.error ? { error: job.error } : {})
    };
}

// Rank an IPv4 address for display/manual entry. Link-local 169.254.0.0/16
// addresses (assigned when an interface has no DHCP lease) are never the
// address the phone connects on, but the old first-interface-wins pick
// happily displayed one while the phone was actually connected via the
// hotspot interface — so they are excluded outright. Private LAN/hotspot
// ranges are preferred, most common home/hotspot ranges first.
function ipPreference(address) {
    const [a, b] = address.split('.').map(Number);
    if (a === 169 && b === 254) return -1; // link-local: never display
    if (a === 192 && b === 168) return 3;
    if (a === 10) return 2;
    if (a === 172 && b >= 16 && b <= 31) return 1;
    return 0;
}

export function getLocalIpAddresses() {
    const candidates = [];
    const interfaces = os.networkInterfaces();
    for (const name of Object.keys(interfaces)) {
        for (const iface of interfaces[name]) {
            if (iface.family === 'IPv4' && !iface.internal && ipPreference(iface.address) >= 0) {
                candidates.push(iface.address);
            }
        }
    }
    // Stable sort: preference descending, original interface order kept
    // within the same preference.
    return candidates.sort((x, y) => ipPreference(y) - ipPreference(x));
}

export function getLocalIpAddress() {
    return getLocalIpAddresses()[0] || '127.0.0.1';
}

export function getCompanionStatus() {
    let linkedPhone = null;
    if (sock && sock.user && sock.user.id) {
        linkedPhone = sock.user.id.split(':')[0].replace(/\D/g, '');
    }
    return {
        status: 'online',
        service: 'ClariStatus-PC-Companion',
        name: os.hostname(),
        localIp: getLocalIpAddress(),
        localIps: getLocalIpAddresses(),
        port: PORT,
        isWhatsAppConnected: isConnected,
        linkedPhone: linkedPhone || config.phone || null,
        defaultPhone: linkedPhone || config.phone || null,
        hasQr: !!currentQRDataUrl
    };
}

export async function logoutAndReset() {
    try {
        // Invalidate any start currently in flight (it must not create a
        // socket from the pre-wipe auth state) and drop any pending reconnect.
        clientGeneration += 1;
        if (reconnectTimer) {
            clearTimeout(reconnectTimer);
            reconnectTimer = null;
        }
        reconnectAttempts = 0;
        endCurrentSocket();
        isConnected = false;
        currentQRDataUrl = null;
        currentRawQR = null;

        if (fs.existsSync(AUTH_DIR)) {
            try {
                fs.rmSync(AUTH_DIR, { recursive: true, force: true, maxRetries: 3, retryDelay: 100 });
            } catch (e) {
                console.warn('[Companion] Error removing AUTH_DIR:', e.message);
            }
        }

        if (fs.existsSync(localAuth)) {
            try {
                fs.rmSync(localAuth, { recursive: true, force: true, maxRetries: 3, retryDelay: 100 });
            } catch (e) {
                console.warn('[Companion] Error removing localAuth:', e.message);
            }
        }

        eventListeners.onConnectionChange({ isConnected: false, reason: 'unlinked' });
        scheduleReconnect(400);
        return { success: true };
    } catch (err) {
        console.error('[Companion] Reset error:', err);
        return { success: false, error: err.message };
    }
}

async function startWhatsAppClient() {
    // Serialise starts: if one is already in flight, remember that another
    // was requested and run it (once) when the in-flight start finishes.
    // A bare early return here would drop the request entirely.
    if (clientStarting) {
        startQueued = true;
        return;
    }
    clientStarting = true;
    const myGeneration = ++clientGeneration;
    try {
        // Close any previous socket BEFORE creating a new one, so two
        // sockets on this auth dir can never be alive at the same time.
        endCurrentSocket();

        if (!fs.existsSync(AUTH_DIR)) {
            fs.mkdirSync(AUTH_DIR, { recursive: true });
        }
        const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR);
        let version = [2, 3000, 1015901307];
        try {
            const fetched = await Promise.race([
                fetchLatestBaileysVersion(),
                new Promise((_, reject) => setTimeout(() => reject(new Error('Timeout')), 2500))
            ]);
            if (fetched?.version) version = fetched.version;
        } catch (e) {
            console.log('[Baileys] Using default protocol version:', version.join('.'));
        }

        // Superseded while awaiting auth/version (e.g. logout/reset or a
        // newer start request): do not create a socket at all.
        if (myGeneration !== clientGeneration) return;

        sock = makeWASocket({
            version,
            auth: state,
            logger: pino({ level: 'silent' }),
            printQRInTerminal: false,
            browser: ['ClariStatus Companion', 'Chrome', '122.0.0']
        });

        sock.ev.on('creds.update', saveCreds);

        sock.ev.on('connection.update', async (update) => {
            // Ignore events from a socket that has been superseded by a
            // newer start (its 'close' must not schedule another reconnect).
            if (myGeneration !== clientGeneration) return;

            const { connection, lastDisconnect, qr } = update;

            if (qr) {
                currentRawQR = qr;
                isConnected = false;
                try {
                    currentQRDataUrl = await QRCode.toDataURL(qr, {
                        width: 320,
                        margin: 2,
                        color: {
                            dark: '#0B0F17',
                            light: '#FFFFFF'
                        }
                    });
                } catch (_) {}

                eventListeners.onQr({ raw: qr, dataUrl: currentQRDataUrl });
                qrcodeTerminal.generate(qr, { small: true });
            }

            if (connection === 'close') {
                isConnected = false;
                const statusCode = (lastDisconnect?.error)?.output?.statusCode;
                const shouldReconnect = statusCode !== DisconnectReason.loggedOut;
                console.log(`[Baileys] WhatsApp connection closed. Reconnecting: ${shouldReconnect}`);
                eventListeners.onConnectionChange({ isConnected: false, shouldReconnect });

                if (shouldReconnect) {
                    scheduleReconnect(nextReconnectDelay());
                } else {
                    console.log('[Baileys] Session logged out. Needs fresh QR code.');
                    logoutAndReset();
                }
            } else if (connection === 'open') {
                isConnected = true;
                reconnectAttempts = 0;
                currentQRDataUrl = null;
                currentRawQR = null;
                console.log('✓ [Baileys] WhatsApp Connected & Ready for 1080p status uploads!');
                eventListeners.onConnectionChange({ isConnected: true });
            }
        });
    } catch (err) {
        console.error('[Baileys] Error starting client:', err);
    } finally {
        clientStarting = false;
        if (startQueued) {
            startQueued = false;
            // Deferred so a queued duplicate start can't run while this one
            // is still unwinding; scheduleReconnect dedups if it is already pending.
            setTimeout(() => startWhatsAppClient(), 0);
        }
    }
}

export function startCompanionServer(callbacks = {}) {
    eventListeners = { ...eventListeners, ...callbacks };

    const app = express();
    app.use(cors());
    app.use(express.json());

    // Health: the only unauthenticated endpoint. Deliberately minimal —
    // no phone number, no QR, no connection detail.
    app.get('/health', (req, res) => {
        res.json({ status: 'ok', service: 'ClariStatus-Companion', hosted: HOSTED });
    });

    // Everything below requires the pairing token when one is configured
    // (always in hosted mode): /status leaks the linked number and /qr
    // serves the WhatsApp pairing QR, so neither may be open.
    app.use(requirePairingToken);

    // Status endpoint for phone
    app.get('/status', (req, res) => {
        res.json(getCompanionStatus());
    });

    // QR image endpoint for UI
    app.get('/qr', (req, res) => {
        res.json({
            isConnected,
            qrDataUrl: currentQRDataUrl
        });
    });

    // Update phone endpoint
    app.post('/set-phone', (req, res) => {
        const { phone } = req.body;
        if (!phone) {
            return res.status(400).json({ error: 'Phone number is required' });
        }
        const cleanPhone = phone.replace(/\D/g, '');
        config.phone = cleanPhone;
        fs.writeFileSync(CONFIG_FILE, JSON.stringify(config, null, 2));
        res.json({ success: true, phone: cleanPhone });
    });

    // Main 1080p status receiver endpoint with live streaming progress
    app.post('/send-hd', (req, res) => {
        try {
            if (!isConnected || !sock) {
                return res.status(503).json({
                    error: 'WhatsApp is not connected yet on PC. Please scan the QR code.'
                });
            }

            let targetPhone = (req.headers['x-target-phone'] || req.query.phone || '').replace(/\D/g, '');
            if (!targetPhone && sock?.user?.id) {
                targetPhone = sock.user.id.split(':')[0].replace(/\D/g, '');
            }
            if (!targetPhone && config.phone) {
                targetPhone = config.phone.replace(/\D/g, '');
            }

            if (!targetPhone) {
                return res.status(400).json({
                    error: 'Target phone number not specified. Provide header x-target-phone or link WhatsApp.'
                });
            }

            const contentLength = parseInt(req.headers['content-length'] || '0', 10);
            const totalMb = contentLength > 0 ? (contentLength / (1024 * 1024)).toFixed(1) : '?';
            let receivedBytes = 0;
            const chunks = [];
            // Set once the body is fully received ('end'); the 'error'
            // handler below marks it failed if the stream dies after that.
            let job = null;

            eventListeners.onUploadEvent({
                type: 'upload_start',
                stage: 'receiving',
                targetPhone,
                totalBytes: contentLength,
                totalMb,
                receivedMb: '0.0',
                percent: 0,
                timestamp: new Date().toLocaleTimeString()
            });

            req.on('data', (chunk) => {
                chunks.push(chunk);
                receivedBytes += chunk.length;
                const percent = contentLength > 0 ? Math.min(95, Math.round((receivedBytes / contentLength) * 100)) : 50;
                const receivedMb = (receivedBytes / (1024 * 1024)).toFixed(1);

                eventListeners.onUploadEvent({
                    type: 'upload_progress',
                    stage: 'receiving',
                    targetPhone,
                    percent,
                    receivedBytes,
                    totalBytes: contentLength,
                    receivedMb,
                    totalMb,
                    timestamp: new Date().toLocaleTimeString()
                });
            });

            req.on('end', () => {
                const videoBuffer = Buffer.concat(chunks);
                if (!videoBuffer.length) {
                    return res.status(400).json({ error: 'No video payload received' });
                }

                const sizeMb = (videoBuffer.length / (1024 * 1024)).toFixed(1);
                job = {
                    jobId: crypto.randomUUID(),
                    status: 'uploading',
                    targetPhone,
                    sizeMb,
                    createdAt: Date.now()
                };
                trackSendJob(job);

                eventListeners.onUploadEvent({
                    type: 'upload_progress',
                    stage: 'transmitting',
                    targetPhone,
                    percent: 98,
                    sizeMb,
                    receivedMb: sizeMb,
                    totalMb: sizeMb,
                    message: 'Injecting 1080p FHD stream to WhatsApp...',
                    timestamp: new Date().toLocaleTimeString()
                });

                // Reply BEFORE the WhatsApp upload: the phone gives up after
                // 60 s, but the WhatsApp CDN upload can take longer on a slow
                // uplink. The 202 only means "received by this PC" — the
                // phone must poll GET /send-status/:jobId for the real
                // outcome ('delivered' / 'failed'). Deliberately no
                // `success: true` here: delivery has not happened yet.
                res.status(202).json({
                    accepted: true,
                    jobId: job.jobId,
                    status: 'uploading',
                    message: 'Video received by your PC — uploading to WhatsApp now. It will appear in your WhatsApp chat shortly; forward it to My Status from there.'
                });

                // Continue the WhatsApp send in the background. The outcome
                // is recorded on the job (polled via /send-status/:jobId)
                // and forwarded to the Electron UI via onUploadEvent.
                // The settle timeout bounds a send that never resolves or
                // rejects (e.g. socket died mid-upload): the job is marked
                // 'failed' instead of staying 'uploading' forever.
                const currentSock = sock;
                (async () => {
                    let settleTimer = null;
                    try {
                        if (!currentSock) {
                            throw new Error('WhatsApp disconnected before the video could be sent. Please reconnect and send again.');
                        }
                        // Masked: full numbers never go to the console/log.
                        console.log(`[Companion] Delivering video to number ending ${targetPhone.slice(-4)}`);
                        let recipientJid = `${targetPhone}@s.whatsapp.net`;
                        // Verify the recipient exists on WhatsApp before
                        // sending: a wrong/unregistered number otherwise
                        // fails deep inside Baileys session setup with a
                        // raw "bad-request" that means nothing to the user.
                        // A verification *error* (network hiccup) must not
                        // block the send — only a definite "not exists".
                        if (typeof currentSock.onWhatsApp === 'function') {
                            try {
                                const [result] = await currentSock.onWhatsApp(targetPhone);
                                if (result && result.exists === false) {
                                    throw new Error("That number doesn't appear to be on WhatsApp — check the country code and digits.");
                                }
                                // Prefer the JID WhatsApp resolved (LID-safe).
                                if (result?.jid) recipientJid = result.jid;
                            } catch (verifyErr) {
                                if (verifyErr.message?.startsWith("That number doesn't appear")) throw verifyErr;
                                console.warn('[Companion] Number verification failed, sending anyway:', verifyErr.message);
                            }
                        }
                        await Promise.race([
                            currentSock.sendMessage(recipientJid, {
                                video: videoBuffer,
                                caption: '1080p Full HD Status (Forward this to My Status)',
                                mimetype: 'video/mp4'
                            }),
                            new Promise((_, reject) => {
                                settleTimer = setTimeout(() => reject(new Error(`Timed out waiting for WhatsApp to accept the video (${Math.round(SEND_JOB_SETTLE_TIMEOUT_MS / 60000)} min). Check WhatsApp — it may still arrive.`)), SEND_JOB_SETTLE_TIMEOUT_MS);
                            })
                        ]);

                        job.status = 'delivered';
                        job.message = '1080p video delivered to WhatsApp! Open WhatsApp, tap Forward (➔), and choose My Status.';
                        eventListeners.onUploadEvent({
                            type: 'upload_success',
                            stage: 'completed',
                            targetPhone,
                            sizeMb,
                            percent: 100,
                            timestamp: new Date().toLocaleTimeString()
                        });
                    } catch (err) {
                        console.error('[Companion] Error delivering video:', err);
                        job.status = 'failed';
                        // Raw Baileys protocol errors ("bad-request") are
                        // meaningless on the phone; translate the known one.
                        job.error = /bad-request/i.test(err.message || '')
                            ? "WhatsApp rejected the send. Check the recipient number is correct and on WhatsApp, then try again."
                            : (err.message || 'Failed to send video via WhatsApp');
                        eventListeners.onUploadEvent({
                            type: 'upload_error',
                            stage: 'failed',
                            error: job.error,
                            timestamp: new Date().toLocaleTimeString()
                        });
                    } finally {
                        if (settleTimer) clearTimeout(settleTimer);
                    }
                })();
            });

            req.on('error', (err) => {
                console.error('[Companion] Stream error:', err);
                // If the body was already in and the 202 already sent, a
                // job exists: a failed stream means the send can no longer
                // be trusted, so mark it failed instead of leaving it
                // 'uploading' forever. (If the error hit mid-body there is
                // no job yet — the phone gets the 500 below.)
                if (job && job.status === 'uploading') {
                    job.status = 'failed';
                    job.error = `Upload stream failed: ${err.message}`;
                }
                eventListeners.onUploadEvent({
                    type: 'upload_error',
                    stage: 'failed',
                    error: err.message,
                    timestamp: new Date().toLocaleTimeString()
                });
                if (!res.headersSent) {
                    res.status(500).json({ error: err.message });
                }
            });

        } catch (err) {
            console.error('[Companion] Error handling /send-hd:', err);
            eventListeners.onUploadEvent({
                type: 'upload_error',
                stage: 'failed',
                error: err.message,
                timestamp: new Date().toLocaleTimeString()
            });
            if (!res.headersSent) {
                res.status(500).json({ error: err.message });
            }
        }
    });

    // Outcome of a /send-hd upload, polled by the phone after the 202 reply.
    // status: 'uploading' (still sending to WhatsApp) | 'delivered' |
    // 'failed' (see `error`). 'delivered' carries the same user-facing
    // `message` /send-hd used to return, so the phone can show it unchanged.
    // Unknown or expired jobId (jobs live in memory only — a companion
    // restart wipes them) answers 404; the phone must treat 404 as
    // 'failed' (stop polling at once), never poll to the end of its window.
    app.get('/send-status/:jobId', (req, res) => {
        const job = sendJobs.get(req.params.jobId);
        if (!job) {
            return res.status(404).json({ error: 'Unknown send job' });
        }
        res.json(publicSendJob(job));
    });

    const localIps = getLocalIpAddresses();
    const serverInstance = app.listen(PORT, BIND, () => {
        console.log(`[Companion] Server running on http://${BIND}:${PORT}` +
            (HOSTED ? ' (hosted mode: pairing token required, discovery off)' :
                (localIps.length > 1 ? ` (also reachable on: ${localIps.slice(1).join(', ')})` : '')));
        startWhatsAppClient();
        // LAN discovery broadcast is own-PC only; hosted mode is reached at
        // a fixed address and must not announce itself on a network.
        if (!HOSTED) startDiscoveryService({ port: PORT, getStatus: getCompanionStatus });
    });
    serverInstance.on('error', (err) => {
        console.error(`[Companion] Could not listen on ${BIND}:${PORT}: ${err.message}` +
            (err.code === 'EADDRINUSE' ? ' — another companion instance is probably already running.' : ''));
        process.exitCode = 1;
    });

    return {
        app,
        serverInstance,
        getStatus: getCompanionStatus,
        logoutAndReset
    };
}

// Direct execution from CLI
if (process.argv[1] === fileURLToPath(import.meta.url)) {
    startCompanionServer();
}
