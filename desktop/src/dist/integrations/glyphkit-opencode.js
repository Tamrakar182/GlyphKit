// Tells GlyphKit when OpenCode works, waits or finishes. Written by `glyphkit setup opencode`,
// which also updates and removes it. Only ids, the folder and the kind of event leave OpenCode:
// never a prompt, an answer or a command. Works with OpenCode 1 (server) and 2 (setup).
import { spawn, spawnSync } from "node:child_process"

const HOOK = "__GLYPHKIT_HOOK__"
// Waited for, a few milliseconds each: the first because the turn follows at once and has to arrive
// second, the others because `opencode run` exits right after them.
const IN_ORDER = new Set(["SessionStart", "Stop", "StopFailure", "Interrupt", "SessionEnd", "SubagentStop"])

function report(session_id, hook_event_name, cwd, more = {}) {
  try {
    const input = JSON.stringify({ session_id, hook_event_name, cwd, ...more })
    if (IN_ORDER.has(hook_event_name)) return void spawnSync(HOOK, ["opencode"], { input, stdio: ["pipe", "ignore", "ignore"], timeout: 1000 })
    const child = spawn(HOOK, ["opencode"], { stdio: ["pipe", "ignore", "ignore"], detached: true })
    child.on("error", () => {})
    child.stdin.on("error", () => {})
    child.stdin.end(input)
    child.unref()
  } catch {}
}

const kind = (name) => String(name ?? "unknown").replace(/([a-z])([A-Z])/g, "$1_$2").toLowerCase().replace(/[^a-z]+/g, "_").slice(0, 40)

/** Reports what happens in sessions. A session with a parent is a subagent of it. */
function reporter(lookUp) {
  const about = new Map()
  const know = async (id) => {
    if (!about.has(id)) about.set(id, await Promise.resolve().then(() => lookUp(id)).catch(() => ({})))
    return about.get(id)
  }
  return {
    created: (id, facts) => {
      about.set(id, facts)
      if (!facts.parent) report(id, "SessionStart", facts.cwd)
    },
    deleted: async (id) => {
      const { parent, cwd } = await know(id)
      about.delete(id)
      if (!parent) report(id, "SessionEnd", cwd)
    },
    started: async (id, turn_id) => {
      const { parent, cwd } = await know(id)
      parent ? report(parent, "SubagentStart", cwd, { agent_id: id }) : report(id, "UserPromptSubmit", cwd, { turn_id })
    },
    ended: async (id, event, error) => {
      const { parent, cwd } = await know(id)
      parent ? report(parent, "SubagentStop", cwd, { agent_id: id }) : report(id, event, cwd, error ? { error: kind(error) } : {})
    },
    asked: async (id, request, question) => {
      const { parent, cwd } = await know(id)
      report(parent ?? id, "PermissionRequest", cwd, { tool_name: question ? "AskUserQuestion" : "permission", tool_input: request })
    },
    answered: async (id) => {
      const { parent, cwd } = await know(id)
      report(parent ?? id, "PostToolUse", cwd)
    },
  }
}

export default {
  id: "glyphkit",

  // OpenCode 1
  async server({ client, directory }) {
    const to = reporter(async (id) => ({ cwd: directory, parent: (await client.session.get({ path: { id } })).data?.parentID }))
    const running = new Map()
    let turns = 0
    return {
      event: async ({ event }) => {
        try {
          const it = event.properties ?? {}
          const id = it.sessionID ?? it.info?.id
          if (!id) return
          if (event.type === "session.created") to.created(id, { cwd: directory, parent: it.info?.parentID })
          else if (event.type === "session.deleted") await to.deleted(id)
          else if (event.type === "session.error" && running.has(id)) running.set(id, it.error?.name ?? "unknown")
          else if (event.type === "permission.asked") await to.asked(id, it.id, false)
          else if (event.type === "question.asked") await to.asked(id, it.id, true)
          else if (["permission.replied", "question.replied", "question.rejected"].includes(event.type)) await to.answered(id)
          else if (event.type === "session.status" && it.status?.type === "idle") {
            if (!running.has(id)) return
            const error = running.get(id)
            running.delete(id)
            await to.ended(id, !error ? "Stop" : error === "MessageAbortedError" ? "Interrupt" : "StopFailure", error)
          } else if (event.type === "session.status" && !running.has(id)) {
            running.set(id, null)
            await to.started(id, `${process.pid}-${Date.now()}-${++turns}`)
          }
        } catch {}
      },
    }
  },

  // OpenCode 2
  async setup(ctx) {
    const here = ctx.location?.directory
    const to = reporter(async (id) => {
      const found = await ctx.session.get({ sessionID: id })
      const session = found?.data ?? found
      return { cwd: session?.location?.directory ?? here, parent: session?.parentID }
    })
    // There is one of these per open folder, and each hears about all of them.
    const seen = (globalThis.__glyphkitSeen ??= new Set())
    const types = [
      "session.created", "session.deleted", "session.execution.started", "session.execution.succeeded", "session.execution.failed",
      "session.execution.interrupted", "permission.asked", "permission.replied", "form.created", "form.replied", "form.cancelled",
    ]
    const stop = new AbortController()
    void (async () => {
      try {
        for await (const event of ctx.event.subscribe({ types, signal: stop.signal })) {
          try {
            if (seen.has(event.id)) continue
            seen.add(event.id)
            if (seen.size > 2000) seen.delete(seen.values().next().value)
            const it = event.data ?? {}
            const id = it.sessionID ?? it.form?.sessionID
            if (!String(id).startsWith("ses")) continue
            if (event.type === "session.created") to.created(id, { cwd: it.location?.directory ?? here, parent: it.parentID })
            else if (event.type === "session.deleted") await to.deleted(id)
            else if (event.type === "session.execution.started") await to.started(id, event.id)
            else if (event.type === "session.execution.succeeded") await to.ended(id, "Stop")
            else if (event.type === "session.execution.failed") await to.ended(id, "StopFailure", it.error?.type)
            else if (event.type === "session.execution.interrupted") await to.ended(id, "Interrupt")
            else if (event.type === "permission.asked") await to.asked(id, it.id, false)
            else if (event.type === "form.created") await to.asked(id, it.form.id, true)
            else await to.answered(id)
          } catch {}
        }
      } catch {}
    })()
    return () => stop.abort()
  },
}
