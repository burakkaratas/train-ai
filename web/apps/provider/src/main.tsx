import { startTelemetry } from "@reservation/telemetry";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./app.tsx";
import { createAppRouter } from "./router.tsx";
import "./styles.css";

const root = document.getElementById("root");
if (!root) {
  throw new Error("#root yok");
}
const router = createAppRouter();
const report = startTelemetry({
  app: "PROVIDER",
  page: () => router.state.matches.at(-1)?.fullPath ?? "/",
});
createRoot(root, { onCaughtError: report, onUncaughtError: report }).render(
  <StrictMode>
    <App router={router} />
  </StrictMode>,
);
