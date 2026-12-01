import { Box, Button, Column, effect, For, HostError, Icon, Loading, observable, pageVisible, RadioButton, resource, Row, Show, signal, Spacer, Text, untrack } from "tinyui-core";
import { cached, events, i18n, linking, session, storage, ui } from "tinyui-native";
import bolt from "@material-symbols/svg-400/outlined/bolt.svg";
import brush from "@material-symbols/svg-400/outlined/brush.svg";
import checkCircle from "@material-symbols/svg-400/outlined/check_circle.svg";
import mic from "@material-symbols/svg-400/outlined/mic.svg";
import starShine from "@material-symbols/svg-400/outlined/star_shine.svg";
import travelExplore from "@material-symbols/svg-400/outlined/travel_explore.svg";
import { apiFailed, checkoutStep } from "../analytics.ts";
import { available, checkout, isPro, paywall, pick, prices, storeOffer, storePurchase, storeRestore, type Plan, type StoreOffer } from "../api.ts";

/** Keys of the server's benefit rows (lib/pro-paywall.js); an unknown key gets the generic check, so new rows need no release. */
const BENEFIT_ICONS: Record<string, string> = { quota: bolt, models: starShine, voice: mic, image_generation: brush, search: travelExplore };

/**
 * Webhook-backed entitlement lands after the purchase; asked again at these delays. Dense at first: a store's webhook
 * is usually there within a second or two, and every gap is time a paying user spends looking at an unchanged page.
 */
const PRO_RETRIES_MS = [0, 1500, 3000, 4500, 6000, 7500, 9000, 12000, 15000];

/**
 * The paywall. Every string is the server's `pro_paywall` first, the package's own as the fallback; no price is ever
 * hard-coded; GitHub Sponsors is never offered here (TrendingAI CLAUDE.md, SubscriptionScreen).
 *
 * Two ways to pay, chosen by the build and not by the user: a build that bills through a store (Google Play; the
 * host's `trendingai.store.*`) shows the store's prices and runs its purchase sheet, and never shows a Paddle link;
 * every other build opens Paddle's checkout outside the App.
 */
export default function Subscription() {
    const t = i18n.t;
    const [remote] = cached("paywall.v1", paywall);
    // the store is asked first: when the build has one, Paddle's prices are not what the user will be charged
    const [priced, priceActions] = resource(async (): Promise<StoreOffer> => {
        let offer: StoreOffer;
        // not knowing is not the same as "no store": a store build must never fall back to Paddle's checkout
        try { offer = await storeOffer(); } catch (e) { failed("store/plans", e); return { store: null, unresolved: true }; }
        if (offer.store) return offer;
        return { store: null, ...(await prices().catch((e: unknown) => { failed("billing/prices", e); return {}; })) };
    });
    const state = observable({ plan: "annual" as Plan, checkingOut: false, restoring: false, confirming: false });
    const [pro, setPro] = signal(storage.get<boolean>("pro.v1") ?? false);
    let awaitingPurchase = false;
    /**
     * A store said the purchase went through and the server has not said Pro yet. The button stays busy for that
     * stretch instead of going back to selling what was just bought; it ends with Pro or with the last ask.
     */
    function confirmPurchase() {
        awaitingPurchase = true;
        state.confirming = true;
        refreshPro();
    }
    /** Bumped by every refresh and by logout: a late answer to an older one is dropped. */
    let generation = 0;

    const text = (remoteText: string | undefined, key: Parameters<typeof t>[0]) => remoteText ?? t(key);
    const copy = () => remote() ?? null;
    const loc = () => i18n.locale();
    const store = () => priced()?.store ?? null;
    const storeCopy = () => (store() === "play_store" ? copy()?.play_store : store() === "app_store" ? copy()?.app_store : null) ?? null;

    function refreshPro() {
        const mine = ++generation;
        // each ask is timed from the first, and a failed one does not end the series
        const delays = awaitingPurchase ? PRO_RETRIES_MS : [0];
        delays.forEach((at, index) => {
            const last = index === delays.length - 1;
            setTimeout(() => {
                if (mine !== generation) return;
                isPro().then((p) => {
                    if (mine !== generation) return;
                    setPro(p);
                    storage.set("pro.v1", p);
                    if (p) { awaitingPurchase = false; generation++; }
                    if (p || last) state.confirming = false;
                }, (e: unknown) => {
                    failed("me", e);
                    if (last && mine === generation) state.confirming = false;
                });
            }, at);
        });
    }
    effect(() => {
        const loggedIn = session.state().loggedIn;
        if (!loggedIn) {
            untrack(() => { generation++; state.confirming = false; setPro(false); storage.set("pro.v1", false); });
            return;
        }
        if (pageVisible()) untrack(refreshPro);
    });

    function selectPlan(plan: Plan) {
        // the plan being bought is the one on screen: no switching while its checkout is running
        if (state.plan === plan || state.checkingOut || state.confirming) return;
        checkoutStep("plan_selected", plan, store());
        state.plan = plan;
    }

    async function onCta() {
        // buying needs a session: the subscription hangs on app_users.user_id
        if (!session.state().loggedIn) { void session.signIn("paywall"); return; }
        if (state.checkingOut || state.confirming) return;
        state.checkingOut = true;
        const plan = state.plan;
        // which way to pay is the host's answer: wait for it (or ask again) before choosing, and sell nothing without it
        let offer = priced();
        if (!offer || offer.unresolved) offer = await priceActions.refetch().catch(() => undefined);
        if (!offer || offer.unresolved) {
            void ui.toast(text(pick(copy()?.checkout_failed, loc()), "subscription.checkoutFailed"));
            state.checkingOut = false;
            return;
        }
        const via = offer.store;
        if (via) {
            try {
                // the store could not be reached when the page opened: ask once more before giving up
                if (!available(priced()) && !available(await priceActions.refetch())) throw new Error("no store prices");
                checkoutStep("opened", plan, via);
                const result = await storePurchase(plan);
                // the entitlement is the server's, written by a webhook that may trail the purchase by seconds
                if (result === "success") confirmPurchase();
                else if (result === "failed") void ui.toast(storeText("purchase_failed", "subscription.store.purchaseFailed"));
            } catch (e) {
                failed("store/purchase", e);
                void ui.toast(storeText("purchase_failed", "subscription.store.purchaseFailed"));
                // the answer was lost, not necessarily the purchase: let the server say
                confirmPurchase();
            } finally {
                state.checkingOut = false;
            }
            return;
        }
        try {
            await linking.openUrl(await checkout(plan));
            checkoutStep("opened", plan, null);
            // the App starts reconciling on its return to the foreground; this page asks again when it is visible
            events.emit("trendingai.checkout.opened", { plan });
            awaitingPurchase = true;
        } catch (e) {
            failed("billing/checkout", e);
            void ui.toast(text(pick(copy()?.checkout_failed, loc()), "subscription.checkoutFailed"));
        } finally {
            state.checkingOut = false;
        }
    }

    const storeText = (key: "refund_note" | "disclosure" | "restore" | "restore_none" | "restore_done" | "purchase_failed", fallback: Parameters<typeof t>[0]) =>
        text(pick(storeCopy()?.[key], loc()), fallback);

    async function onRestore() {
        if (state.restoring) return;
        state.restoring = true;
        try {
            const restored = await storeRestore();
            if (restored) confirmPurchase();
            void ui.toast(restored ? storeText("restore_done", "subscription.store.restoreDone")
                : restored === false ? storeText("restore_none", "subscription.store.restoreNone")
                : storeText("purchase_failed", "subscription.store.purchaseFailed"));
        } catch (e) {
            failed("store/restore", e);
            void ui.toast(storeText("purchase_failed", "subscription.store.purchaseFailed"));
        } finally {
            state.restoring = false;
        }
    }

    const benefits = () => (copy()?.benefits ?? []).flatMap((row) => {
        const line = pick(row.text, loc());
        return line ? [{ icon: BENEFIT_ICONS[row.icon ?? ""] ?? checkCircle, text: line }] : [];
    });
    const ctaText = () => {
        const cta = copy()?.cta;
        if (!session.state().loggedIn) return text(pick(cta?.sign_in, loc()), "subscription.cta.signIn");
        return available(priced()) ? text(pick(cta?.subscribe, loc()), "subscription.cta.subscribe") : text(pick(cta?.view_price, loc()), "subscription.cta.viewPrice");
    };
    const badge = () => {
        const percent = priced()?.annual_savings_percent;
        return percent == null ? undefined : t("subscription.savings", { percent: `${percent}%` });
    };

    return (
        <Column width="fill" height="fill" scroll paddingHorizontal={16}>
            <Spacer height={8} />
            <Text text={text(pick(copy()?.title, loc()), "subscription.title")} style="headlineMedium" align="center" width="fill" />
            <Spacer height={8} />
            <Text text={text(pick(copy()?.subtitle, loc()), "subscription.intro")} style="bodyMedium" color="onSurfaceVariant" align="center" width="fill" />

            <Spacer height={24} />
            <Show when={benefits().length > 0} fallback={() => <Text text={t("subscription.benefitsFallback")} style="bodyLarge" align="center" width="fill" />}>
                {() => (
                    <Column gap={16}>
                        <For each={benefits()} key={(b) => b.text}>
                            {(b) => (
                                <Row align="center" gap={16}>
                                    <Icon icon={b().icon} tint="primary" />
                                    <Text text={b().text} style="bodyLarge" />
                                </Row>
                            )}
                        </For>
                    </Column>
                )}
            </Show>

            <Spacer height={24} />
            <Show when={!priceActions.loading()} fallback={() => <Box width="fill" paddingVertical={24} align="center"><Loading /></Box>}>
                {() => (
                    <Column gap={8}>
                        <PlanCard title={t("subscription.plan.annual")} unit={t("subscription.plan.annualUnit")} price={priced()?.annual?.formatted}
                            badge={badge()} selected={state.plan === "annual"} onClick={() => selectPlan("annual")} />
                        <PlanCard title={t("subscription.plan.monthly")} unit={t("subscription.plan.monthlyUnit")} price={priced()?.monthly?.formatted}
                            badge={undefined} selected={state.plan === "monthly"} onClick={() => selectPlan("monthly")} />
                    </Column>
                )}
            </Show>

            <Spacer height={16} />
            {/* a Pro user reaching this page (deep link, back stack) is not sold to */}
            <Show when={pro()} fallback={() => (
                <Button width="fill" enabled={!state.checkingOut && !state.confirming} onClick={() => void onCta()} text={ctaText()}>
                    <Show when={state.checkingOut || state.confirming}>{() => <Loading color="onPrimary" />}</Show>
                </Button>
            )}>
                {() => <Text text={text(pick(copy()?.already_pro, loc()), "subscription.alreadyPro")} style="bodyMedium" color="onSurfaceVariant" />}
            </Show>

            <Spacer height={12} />
            {/* a store handles its own refunds: the 14-day promise is Paddle's and is never shown beside a store's button.
                Until the store has answered nobody knows which checkout this is (a first billing connection takes seconds), so no promise is shown yet */}
            <Show when={store()} fallback={() => (
                // a fallback is exactly one node, so the conditional line sits inside a Column
                <Column>
                    <Show when={priced() && !priced()?.unresolved}>
                        {() => <Text text={text(pick(copy()?.refund_note, loc()), "subscription.refundNote")} style="bodySmall" color="onSurfaceVariant" />}
                    </Show>
                </Column>
            )}>
                {() => (
                    <Column gap={8}>
                        <Text text={storeText("disclosure", "subscription.store.disclosure")} style="bodySmall" color="onSurfaceVariant" />
                        <Text text={storeText("refund_note", "subscription.store.refundNote")} style="bodySmall" color="onSurfaceVariant" />
                        {/* restoring needs the account the purchase is filed under, and a Pro user has nothing to restore */}
                        <Show when={session.state().loggedIn && !pro()}>
                            {() => <Button variant="text" enabled={!state.restoring && !state.confirming} onClick={() => void onRestore()} text={storeText("restore", "subscription.store.restore")} />}
                        </Show>
                    </Column>
                )}
            </Show>
            <Spacer height={24} />
        </Column>
    );
}

function failed(endpoint: string, e: unknown) {
    apiFailed(endpoint, e instanceof HostError && e.status !== undefined ? e.status : -1);
}

interface PlanCardProps {
    title: string;
    unit: string;
    price: string | undefined;
    badge: string | undefined;
    selected: boolean;
    onClick: () => void;
}

/** Annual is preselected and carries the savings badge — all there is of "annual first"; monthly sits beside it, never folded. */
function PlanCard(p: PlanCardProps) {
    return (
        <Row
            width="fill"
            align="center"
            padding={12}
            cornerRadius={12}
            background={p.selected ? "secondaryContainer" : "surfaceContainer"}
            borderWidth={p.selected ? 2 : 0}
            borderColor="primary"
            role="radio"
            selected={p.selected}
            onClick={() => p.onClick()}
        >
            <RadioButton selected={p.selected} />
            <Column weight={1}>
                <Row align="center" gap={8}>
                    <Text text={p.title} style="titleSmall" />
                    <Show when={p.badge}>
                        {() => (
                            <Box background="primary" cornerRadius={4} paddingHorizontal={6} paddingVertical={2}>
                                <Text text={p.badge ?? ""} style="labelSmall" color="onPrimary" />
                            </Box>
                        )}
                    </Show>
                </Row>
                {/* no price, no line: better no number than one that may be wrong */}
                <Show when={p.price}>{() => <Text text={`${p.price} · ${p.unit}`} style="bodyMedium" color="onSurfaceVariant" />}</Show>
            </Column>
        </Row>
    );
}
