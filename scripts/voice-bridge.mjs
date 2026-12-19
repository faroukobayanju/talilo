import { createServer } from 'node:http';

const host = '127.0.0.1';
const port = 8765;
const sampleRate = 16_000;
const maxWav = 44 + 5 * sampleRate * 2;
const maxJson = 4_096;
const maxSpeech = 512 * 1024;
const timeoutMs = 15_000;
const apiKey = process.env.SPITCH_API_KEY?.trim();
const upstream = 'https://api.spitch.app/v1';

class RequestError extends Error {
    constructor(status, code) {
        super(code);
        this.status = status;
    }
}

function send(response, status, type, body) {
    if (response.destroyed || response.writableEnded) return;
    response.writeHead(status, {
        'Content-Type': type,
        'Content-Length': body.length,
        'Cache-Control': 'no-store',
        'Connection': 'close',
        'X-Content-Type-Options': 'nosniff',
    });
    response.end(body);
}

function json(response, status, value) {
    send(response, status, 'application/json', Buffer.from(JSON.stringify(value)));
}

function readRequest(request, limit) {
    const declared = Number(request.headers['content-length']);
    if (declared > limit) return Promise.reject(new RequestError(413, 'payload_too_large'));

    return new Promise((resolve, reject) => {
        const chunks = [];
        let size = 0;
        const timer = setTimeout(() => {
            request.pause();
            reject(new RequestError(408, 'request_timeout'));
        }, 5_000);
        request.on('data', chunk => {
            size += chunk.length;
            if (size > limit) {
                request.pause();
                clearTimeout(timer);
                reject(new RequestError(413, 'payload_too_large'));
            } else {
                chunks.push(chunk);
            }
        });
        request.once('end', () => {
            clearTimeout(timer);
            resolve(Buffer.concat(chunks, size));
        });
        request.once('error', () => {
            clearTimeout(timer);
            reject(new RequestError(400, 'request_incomplete'));
        });
    });
}

function validateWav(bytes) {
    if (bytes.length <= 44 || bytes.length % 2 ||
        bytes.toString('ascii', 0, 4) !== 'RIFF' ||
        bytes.readUInt32LE(4) !== bytes.length - 8 ||
        bytes.toString('ascii', 8, 16) !== 'WAVEfmt ' ||
        bytes.readUInt32LE(16) !== 16 || bytes.readUInt16LE(20) !== 1 ||
        bytes.readUInt16LE(22) !== 1 || bytes.readUInt32LE(24) !== sampleRate ||
        bytes.readUInt32LE(28) !== sampleRate * 2 || bytes.readUInt16LE(32) !== 2 ||
        bytes.readUInt16LE(34) !== 16 || bytes.toString('ascii', 36, 40) !== 'data' ||
        bytes.readUInt32LE(40) !== bytes.length - 44) {
        throw new RequestError(400, 'invalid_pcm_wav');
    }
}

async function callSpitch(path, body, signal, limit, contentType) {
    const headers = { Authorization: 'Bearer ' + apiKey };
    if (contentType) headers['Content-Type'] = contentType;
    const reply = await fetch(upstream + path, { method: 'POST', headers, body, signal, redirect: 'error' });
    if (!reply.ok || !reply.body) {
        await reply.body?.cancel();
        throw new RequestError(502, 'provider_unavailable');
    }
    const reader = reply.body.getReader();
    const chunks = [];
    let size = 0;
    try {
        for (;;) {
            const { done, value } = await reader.read();
            if (done) break;
            size += value.length;
            if (size > limit) {
                await reader.cancel();
                throw new RequestError(502, 'provider_response_too_large');
            }
            chunks.push(value);
        }
    } finally {
        reader.releaseLock();
    }
    return Buffer.concat(chunks, size);
}

function speakText(bytes) {
    try {
        const value = JSON.parse(bytes.toString('utf8'))?.text;
        if (typeof value === 'string' && value.trim() && value.length <= 500) return value.trim();
    } catch {
        // The same error is returned for missing text and invalid JSON.
    }
    throw new RequestError(400, 'invalid_text');
}

let activeRequests = 0;

const server = createServer({ headersTimeout: 5_000, requestTimeout: 7_000, maxHeaderSize: 4_096 }, async (req, res) => {
    if (req.headers.host !== host + ':' + port || req.headers.origin) {
        json(res, 403, { error: 'loopback_only' });
        return;
    }
    if (req.method === 'GET' && req.url === '/health') {
        json(res, 200, { ready: Boolean(apiKey) });
        return;
    }
    const transcribe = req.url === '/transcribe';
    if (req.method !== 'POST' || (!transcribe && req.url !== '/speak')) {
        json(res, 404, { error: 'unknown_route' });
        return;
    }
    const expectedType = transcribe ? 'audio/wav' : 'application/json';
    if (req.headers['content-type']?.split(';', 1)[0].trim() !== expectedType) {
        json(res, 415, { error: 'unsupported_content_type' });
        return;
    }
    if (!apiKey) {
        json(res, 503, { error: 'provider_key_missing' });
        return;
    }
    if (activeRequests >= 2) {
        json(res, 429, { error: 'bridge_busy' });
        return;
    }

    activeRequests += 1;
    const client = new AbortController();
    const deadline = AbortSignal.timeout(timeoutMs);
    const signal = AbortSignal.any([client.signal, deadline]);
    res.once('close', () => client.abort());
    try {
        if (transcribe) {
            const audio = await readRequest(req, maxWav);
            validateWav(audio);
            const form = new FormData();
            form.set('content', new Blob([audio], { type: 'audio/wav' }), 'command.wav');
            form.set('language', 'yo');
            form.set('special_words', 'Talilo');
            const reply = await callSpitch('/transcriptions', form, signal, 16_384);
            const text = JSON.parse(reply.toString('utf8'))?.text;
            if (typeof text !== 'string' || text.length > 1_000) throw new RequestError(502, 'invalid_transcription');
            json(res, 200, { text });
        } else {
            const text = speakText(await readRequest(req, maxJson));
            const body = JSON.stringify({ text, language: 'yo', voice: 'sade', format: 'mp3' });
            const speech = await callSpitch('/speech', body, signal, maxSpeech, 'application/json');
            if (speech.length === 0) throw new RequestError(502, 'empty_speech');
            send(res, 200, 'audio/mpeg', speech);
        }
    } catch (error) {
        if (error instanceof RequestError) {
            json(res, error.status, { error: error.message });
        } else if (deadline.aborted) {
            json(res, 504, { error: 'provider_timeout' });
        } else {
            json(res, 502, { error: 'provider_unavailable' });
        }
    } finally {
        activeRequests -= 1;
    }
});

server.maxConnections = 12;
server.setTimeout(17_000, socket => socket.destroy());
server.on('error', error => {
    console.error('Talilo voice bridge could not start (' + error.code + ').');
    process.exitCode = 1;
});
server.listen(port, host, () => {
    console.log('Talilo voice bridge listening on ' + host + ':' + port);
    if (!apiKey) console.log('SPITCH_API_KEY is missing. Speech requests are disabled.');
});
