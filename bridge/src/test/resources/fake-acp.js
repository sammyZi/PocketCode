// A stand-in for the Claude Code ACP adapter: answers the calls PocketCode makes, with fixed updates.
const rl = require("readline").createInterface({ input: process.stdin });
const send = (m) => process.stdout.write(JSON.stringify({ jsonrpc: "2.0", ...m }) + "\n");
const update = (u) => send({ method: "session/update", params: { sessionId: "s1", update: u } });
let promptId = null;
rl.on("line", (line) => {
  const m = JSON.parse(line);
  if (m.method === "initialize") send({ id: m.id, result: { protocolVersion: 1 } });
  else if (m.method === "session/list") send({ id: m.id, result: { sessions: [{ sessionId: "s1", cwd: "/work", title: "Fix tests", updatedAt: "2026-01-02T03:04:05Z" }] } });
  else if (m.method === "session/load") {
    update({ sessionUpdate: "user_message_chunk", content: { type: "text", text: "earlier question" }, messageId: "u0" });
    update({ sessionUpdate: "agent_message_chunk", content: { type: "text", text: "earlier " }, messageId: "a0" });
    update({ sessionUpdate: "agent_message_chunk", content: { type: "text", text: "answer" }, messageId: "a0" });
    send({ id: m.id, result: { modes: { currentModeId: "auto", availableModes: [{ id: "default", name: "Manual" }, { id: "auto", name: "Auto" }] }, configOptions: [{ id: "model", options: [{ value: "default", name: "Default" }, { value: "haiku", name: "Haiku" }] }] } });
  } else if (m.method === "session/prompt" && m.params.prompt[0].text === "in background") {
    update({ sessionUpdate: "async_task_spawned", asyncTaskId: "bg1", name: "Bash", taskType: "local_bash", description: "npm run dev", canStop: true });
    update({ sessionUpdate: "async_task_progress", asyncTaskId: "bg1", summary: "listening on 5173" });
    send({ id: m.id, result: { stopReason: "end_turn" } });
  } else if (m.method === "_session/async_task/stop") {
    update({ sessionUpdate: "async_task_state_update", asyncTaskId: m.params.asyncTaskId, state: "stopped" });
    send({ id: m.id, result: { stopped: true } });
  } else if (m.method === "session/prompt" && m.params.prompt[0].text === "ask me") {
    promptId = m.id;
    send({ id: "el-1", method: "elicitation/create", params: { mode: "form", sessionId: "s1", message: "Which database?", requestedSchema: { type: "object", properties: {
      question_0: { type: "string", title: "Database", oneOf: [{ const: "Postgres", title: "Postgres" }, { const: "SQLite", title: "SQLite", description: "file-based" }] },
      question_0_custom: { type: "string", title: "Other" } } } } });
  } else if (m.id === "el-1") {
    update({ sessionUpdate: "agent_message_chunk", content: { type: "text", text: "Got " + JSON.stringify(m.result) }, messageId: "a2" });
    send({ id: promptId, result: { stopReason: "end_turn" } });
  } else if (m.method === "session/prompt") {
    promptId = m.id;
    update({ sessionUpdate: "agent_thought_chunk", content: { type: "text", text: "Need to list files" } });
    update({ sessionUpdate: "tool_call", toolCallId: "t1", title: "ls", kind: "execute", status: "pending", rawInput: { command: "ls" }, _meta: { claudeCode: { toolName: "Bash" } } });
    send({ id: "perm-1", method: "session/request_permission", params: { sessionId: "s1", toolCall: { toolCallId: "t1", kind: "execute", title: "ls" },
      options: [{ optionId: "yes", kind: "allow_once", name: "Allow" }, { optionId: "always", kind: "allow_always", name: "Always" }, { optionId: "no", kind: "reject_once", name: "Deny" }] } });
  } else if (m.id === "perm-1") {
    const ok = m.result.outcome.optionId === "yes";
    update({ sessionUpdate: "tool_call_update", toolCallId: "t1", status: ok ? "completed" : "failed", rawOutput: ok ? "a.txt" : "denied" });
    update({ sessionUpdate: "agent_message_chunk", content: { type: "text", text: "Found a.txt" }, messageId: "a1" });
    send({ id: promptId, result: { stopReason: "end_turn", usage: { inputTokens: 5, outputTokens: 7 } } });
  } else if (m.method === "_session/steering") {
    send({ id: m.id, result: { outcome: "injected" } });
  } else if (m.method === "session/fork") {
    send({ id: m.id, result: { sessionId: m.params.cursorId ? "s3" : "s2" } });
  } else if (m.method === "quota/status") {
    send({ id: m.id, result: { pools: [{ poolId: "plan", label: "Plan", meters: [{ meterId: "five_hour", label: "5-hour", usedPercent: 42 }] }] } });
  } else if (m.method === "session/set_mode") {
    update({ sessionUpdate: "current_mode_update", currentModeId: m.params.modeId });
    send({ id: m.id, result: {} });
  } else if (m.id !== undefined && m.method) send({ id: m.id, result: {} });
});
