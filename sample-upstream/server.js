// A tiny stand-in for a real backend, so the gateway has something to protect.
// GET /anything        -> JSON describing the request it received
// GET /slow?ms=250     -> same, after a delay
const http = require('node:http');

const port = Number(process.env.PORT || 9000);

const server = http.createServer((req, res) => {
  const url = new URL(req.url, 'http://upstream');
  const delay = Math.min(Number(url.searchParams.get('ms') || 0), 5000);

  const respond = () => {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({
      service: 'sample-upstream',
      method: req.method,
      path: url.pathname,
      query: Object.fromEntries(url.searchParams),
      user: req.headers['x-gatekeeper-user'] || null,
      keyId: req.headers['x-gatekeeper-key-id'] || null,
      time: new Date().toISOString(),
    }));
  };

  if (delay > 0) {
    setTimeout(respond, delay);
  } else {
    respond();
  }
});

server.listen(port, () => console.log(`sample-upstream listening on ${port}`));
