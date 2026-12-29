import { readFileSync } from "node:fs";
import { request } from "node:http";
import { createServer } from "node:https";
import process from "node:process";

const [key, cert] = process.argv.slice(2);
createServer({ key: readFileSync(key), cert: readFileSync(cert) }, (incoming, response) => {
  if (incoming.headers.host !== "localhost:3443" || !incoming.url.startsWith("/")) {
    response.writeHead(400).end();
    return;
  }
  const upstream = request({
    hostname: "127.0.0.1", port: 3000, method: incoming.method, path: incoming.url,
    headers: { ...incoming.headers, "x-forwarded-proto": "https", "x-forwarded-host": "localhost:3443" },
  }, result => {
    response.writeHead(result.statusCode, result.headers);
    result.pipe(response);
  });
  upstream.on("error", () => response.writeHead(502).end());
  incoming.pipe(upstream);
}).listen(3443, "127.0.0.1");
