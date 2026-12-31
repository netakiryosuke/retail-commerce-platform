import type { NextConfig } from "next";

// Keep development commands from writing project instructions under apps/.
const config: NextConfig = {
  agentRules: false,
  experimental: { agentUpgrade: false },
};

export default config;
