import type { Achievement, ConnectionDetails } from "@/lib/developer/schema";
import type { EmbedConfig } from "@/lib/developer/embeds";

export type Overview = {
  timeZone: string | null;
  mcpEndpoint?: string | null;
  activities: { id: string; name: string }[];
  connections: (ConnectionDetails & {
    id: string; kind: "api" | "mcp"; createdAt: number; revokedAt: number | null; expiresAt: number | null; lastUse: number | null;
    requests: number; errors: number; limited: number; windowRequests: number; limit: number;
  })[];
  embeds: (EmbedConfig & { id: string; createdAt: number; revokedAt?: number; live: number; lastUse?: number;
    usage?: Partial<Record<"iframe" | "svg" | "json" | "streams" | "streamLimited" | "streamErrors", number>> })[];
  achievements: (Achievement & { id: string; status: { progress: number; threshold: number; reached: boolean } | null })[];
};
