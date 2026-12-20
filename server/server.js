// Talky-Server: kleiner Chat-Server ohne Abhängigkeiten.
// Start: node server/server.js
// Mit Passwort: PASSWORD=geheim node server/server.js   (Port ändern: PORT=4000 ...)
const http = require('http');
const fs = require('fs');
const path = require('path');

const PORT = process.env.PORT || 3000;
const PASSWORD = process.env.PASSWORD || '';
const FILE = path.join(__dirname, 'messages.json');

let msgs = [];
try { msgs = JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch (e) {}
let nextId = msgs.length ? msgs[msgs.length - 1].id + 1 : 1;
const save = () => fs.writeFile(FILE, JSON.stringify(msgs), () => {});

http.createServer((req, res) => {
  const u = new URL(req.url, 'http://localhost');
  res.setHeader('Content-Type', 'application/json; charset=utf-8');

  if (u.pathname === '/ping') return res.end(JSON.stringify({ talky: true, auth: !!PASSWORD }));

  if (u.pathname !== '/messages') { res.statusCode = 404; return res.end('{}'); }

  if (PASSWORD && req.headers['x-talky-key'] !== PASSWORD) { res.statusCode = 401; return res.end('{}'); }

  if (req.method === 'GET') {
    const since = Number(u.searchParams.get('since')) || 0;
    return res.end(JSON.stringify(msgs.filter(m => m.id > since)));
  }

  if (req.method === 'POST') {
    let body = '';
    req.on('data', d => { body += d; if (body.length > 10000) req.destroy(); });
    req.on('end', () => {
      try {
        const j = JSON.parse(body);
        const user = String(j.user || '?').slice(0, 30);
        const text = String(j.text || '').slice(0, 2000);
        if (!text.trim()) { res.statusCode = 400; return res.end('{}'); }
        const m = { id: nextId++, user, text, ts: Date.now() };
        msgs.push(m);
        if (msgs.length > 1000) msgs = msgs.slice(-1000);
        save();
        res.end(JSON.stringify(m));
      } catch (e) {
        res.statusCode = 400;
        res.end('{}');
      }
    });
    return;
  }

  res.statusCode = 405;
  res.end('{}');
}).listen(PORT, '0.0.0.0', () => console.log('Talky-Server läuft auf Port ' + PORT + (PASSWORD ? ' (mit Passwort)' : ' (OHNE Passwort)')));
