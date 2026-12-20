import { Type } from "typebox";
import { mkdirSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import {
  createAgentSession,
  DefaultResourceLoader,
  ModelRuntime,
  SessionManager,
  SettingsManager,
} from "@earendil-works/pi-coding-agent";

const cwd = process.cwd();
const agentDir = resolve(cwd, "../.runtime/pi-agent");
const authPath = resolve(agentDir, "auth.json");
mkdirSync(agentDir, { recursive: true });

const key = process.env.DEEPSEEK_API_KEY;
if (!key) throw new Error("DEEPSEEK_API_KEY missing");

const runtime = await ModelRuntime.create({ authPath, modelsPath: null, refreshOnCreate: false });
try {
  await runtime.setRuntimeApiKey("deepseek", key);
} catch (error) {
  console.error("credential setup failed:", error?.message ?? "unknown");
  process.exit(1);
}
const model = runtime.getModel("deepseek", "deepseek-flash");
if (!model) throw new Error("deepseek-flash model missing");

const answerSchema = Type.Object({
  answer: Type.String(),
  claims: Type.Array(Type.Object({
    text: Type.String(),
    claimType: Type.Union([
      Type.Literal("FACT"),
      Type.Literal("VISUAL_OBSERVATION"),
      Type.Literal("CREATIVE_SUGGESTION"),
      Type.Literal("UNKNOWN"),
    ]),
    sourceIds: Type.Array(Type.String()),
    assetIds: Type.Array(Type.String()),
  })),
  unknowns: Type.Array(Type.String()),
});

let submitted = null;
const submitAnswer = {
  name: "submit_answer",
  label: "Submit answer",
  description: "Submit the final structured answer. Call exactly once.",
  parameters: answerSchema,
  async execute(_toolCallId, params) {
    submitted = params;
    return {
      content: [{ type: "text", text: "Answer accepted." }],
      details: { accepted: true },
      terminate: true,
    };
  },
};

const loader = new DefaultResourceLoader({
  cwd,
  agentDir,
  systemPromptOverride: () => "You are a test assistant. You must call submit_answer exactly once with the requested content.",
  agentsFilesOverride: () => ({ agentsFiles: [] }),
  skillsOverride: () => ({ skills: [], diagnostics: [] }),
  promptsOverride: () => ({ prompts: [], diagnostics: [] }),
});
await loader.reload();

const { session } = await createAgentSession({
  cwd,
  agentDir,
  model,
  modelRuntime: runtime,
  thinkingLevel: "off",
  noTools: "builtin",
  customTools: [submitAnswer],
  sessionManager: SessionManager.inMemory(),
  settingsManager: SettingsManager.inMemory(),
  resourceLoader: loader,
});

session.subscribe((event) => console.log("event", event.type));

await session.prompt("Call submit_answer once. answer='ok', claims=[], unknowns=[].");
console.log("submitted", JSON.stringify(submitted));
