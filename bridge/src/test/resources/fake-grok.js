// A stand-in for `grok agent stdio`, only as its docs describe it: initialize, authenticate, session/new, session/prompt.
// Everything else is "method not found", as an agent without it would answer.
const rl = require("readline").createInterface({ input: process.stdin });
const send = (m) => process.stdout.write(JSON.stringify({ jsonrpc: "2.0", ...m }) + "\n");
let authed = null;
rl.on("line", (line) => {
  const m = JSON.parse(line);
  if (m.method === "initialize") send({ id: m.id, result: { protocolVersion: 1, authMethods: [{ id: "xai.api_key" }, { id: "cached_token" }] } });
  else if (m.method === "authenticate") { authed = m.params.methodId; send({ id: m.id, result: {} }); }
  else if (m.method === "session/new") send({ id: m.id, result: { sessionId: authed ? "g1" : null } });
  else if (m.method === "session/prompt") {
    send({ method: "session/update", params: { sessionId: "g1", update: { sessionUpdate: "agent_message_chunk", content: { type: "text", text: "signed in by " + authed } } } });
    send({ id: m.id, result: { stopReason: "end_turn" } });
  } else if (m.id !== undefined && m.method) send({ id: m.id, error: { code: -32601, message: "Method not found: " + m.method } });
});
