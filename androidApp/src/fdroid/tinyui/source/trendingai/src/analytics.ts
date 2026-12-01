// The page's events, the one place they are named; the vocabulary is TrendingAI's docs/telemetry-vocabulary.md.
import { analytics } from "tinyui-native";
import type { Plan, Store } from "./api.ts";

/** `store` is sent only on the store's path; the Paddle path leaves the property out rather than empty. */
export const checkoutStep = (step: "plan_selected" | "opened", plan: Plan, store: Store | null) =>
    analytics.track("checkout_step", store ? { step, plan, store } : { step, plan });

/** Same event the App's native requests send when an API call fails; status is -1 without a response. */
export const apiFailed = (endpoint: string, status: number) => analytics.track("api_failed", { endpoint, status });
