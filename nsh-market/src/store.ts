import { batch, host, signal } from "nsh";
import {
  INITIAL_MOCK_PERPS_ENTRIES,
  INITIAL_MOCK_SPOT_ENTRIES,
  MOCK_BANNERS,
  MOCK_INDICATOR,
} from "./mockData";
import { applyHostTheme } from "./theme";
import {
  DEFAULT_MARKET_STRINGS,
  defaultSortState,
  defaultSubTabs,
  nextSortState,
  type GlobalMarketIndicator,
  type MarketBanner,
  type MarketBannerAction,
  type MarketDisplaySettings,
  type MarketListEntry,
  type MarketPriceChangePeriod,
  type MarketSortColumn,
  type MarketSortState,
  type MarketStrings,
  type MarketSubTab,
  type MarketTopTab,
  type MarketUiState,
} from "./types";

const initialParams = (host.params ?? {}) as Record<string, unknown>;
if (
  initialParams.theme === "light" ||
  initialParams.theme === "dark" ||
  initialParams.theme === "system"
) {
  applyHostTheme(initialParams.theme);
}

const initialQuoteReversed = Boolean(initialParams.quoteColorReversed);
const initialPeriod: MarketPriceChangePeriod =
  initialParams.priceChangePeriod === "TWENTY_FOUR_HOURS" ? "TWENTY_FOUR_HOURS" : "SEVEN_DAYS";

const isInitialHostMode = initialParams.mode === "host";
const mode = signal<"mock" | "host">(isInitialHostMode ? "host" : "mock");
const selectedTopTab = signal<MarketTopTab>("CRYPTO");
const selectedSubTabs = signal<Record<MarketTopTab, MarketSubTab | null>>(defaultSubTabs());
const sortState = signal<MarketSortState>(defaultSortState("CRYPTO", "TRENDING"));
const displaySettings = signal<MarketDisplaySettings>({
  quoteColorReversed: initialQuoteReversed,
  priceChangePeriod: initialPeriod,
});

// Local mock datasets (used when mode() === "mock")
const mockSpotEntries = signal<MarketListEntry[]>(INITIAL_MOCK_SPOT_ENTRIES);
const mockPerpsEntries = signal<MarketListEntry[]>(INITIAL_MOCK_PERPS_ENTRIES);
const dismissedBannerIds = signal<string[]>([]);

// Host-pushed state (used when mode() === "host" in Phase 2)
const hostEntries = signal<MarketListEntry[]>([]);
const hostBanners = signal<MarketBanner[]>([]);
const hostIndicator = signal<GlobalMarketIndicator | null>(
  isInitialHostMode ? null : MOCK_INDICATOR,
);
const isLoading = signal(isInitialHostMode);
const hasLoadedLocalData = signal(!isInitialHostMode);
const hasError = signal(false);
const isAddingRecommendations = signal(false);
const hostIsShowingRecommendations = signal(false);
const strings = signal<MarketStrings>(DEFAULT_MARKET_STRINGS);
const pendingFavoriteIds = new Set<string>();
const optimisticFavorites = signal<Record<string, boolean>>({});
const scrollResetToken = signal(0);

interface CachedTabSnapshot {
  entries: MarketListEntry[];
  banners: MarketBanner[];
  isShowingRecommendations: boolean;
  hasLoadedLocalData: boolean;
  hasError: boolean;
  period: MarketPriceChangePeriod;
}

const hostTabCache = new Map<string, CachedTabSnapshot>();
const hostBannersByTab = new Map<MarketTopTab, MarketBanner[]>();
let pendingHostTarget: {
  topTab: MarketTopTab;
  subTab: MarketSubTab | null;
  expiresAt: number;
} | null = null;

function tabCacheKey(
  topTab: MarketTopTab,
  subTab: MarketSubTab | null,
  sort: MarketSortState,
): string {
  return `${topTab}:${subTab ?? ""}:${sort.column ?? ""}:${sort.direction}`;
}

function invalidateFavoriteTabCaches() {
  for (const key of Array.from(hostTabCache.keys())) {
    if (key.startsWith("WATCHLIST:") || key.includes(":FAVORITE:")) {
      hostTabCache.delete(key);
    }
  }
}

function updateCachedEntryFavorite(stableId: string, favored: boolean) {
  for (const [key, snap] of hostTabCache.entries()) {
    let changed = false;
    const nextEntries = snap.entries.map((item) => {
      if (item.stableId === stableId && item.isFavored !== favored) {
        changed = true;
        return { ...item, isFavored: favored };
      }
      return item;
    });
    if (changed) {
      hostTabCache.set(key, { ...snap, entries: nextEntries });
    }
  }
}

function removeBannerFromCaches(bannerId: string) {
  hostBanners.update((list) => list.filter((b) => b.id !== bannerId));
  for (const [tab, list] of hostBannersByTab.entries()) {
    const filtered = list.filter((b) => b.id !== bannerId);
    if (filtered.length !== list.length) {
      hostBannersByTab.set(tab, filtered);
    }
  }
  for (const [key, snap] of hostTabCache.entries()) {
    const filtered = snap.banners.filter((b) => b.id !== bannerId);
    if (filtered.length !== snap.banners.length) {
      hostTabCache.set(key, { ...snap, banners: filtered });
    }
  }
}

// UI overlay state
const showDisplaySettings = signal(false);
const toastMessage = signal<string | null>(null);
const refreshing = signal(false);
let toastTimer: ReturnType<typeof setTimeout> | null = null;

export function showToast(message: string) {
  if (toastTimer !== null) {
    clearTimeout(toastTimer);
  }
  toastMessage.set(message);
  toastTimer = setTimeout(() => {
    toastMessage.set(null);
    toastTimer = null;
  }, 1800);
}

export const currentToast = () => toastMessage();
export const isDisplaySettingsOpen = () => showDisplaySettings();
export const setDisplaySettingsOpen = (open: boolean) => showDisplaySettings.set(open);
export const isRefreshing = () => refreshing();
export const currentMode = () => mode();
export const currentTopTab = () => selectedTopTab();
export const currentSubTab = (): MarketSubTab | null => selectedSubTabs()[selectedTopTab()] ?? null;
export const currentSortState = () => sortState();
export const currentDisplaySettings = () => displaySettings();
export const currentIsLoading = () => isLoading();
export const currentHasLoadedLocalData = () => hasLoadedLocalData();
export const currentHasError = () => hasError();
export const currentIsAddingRecommendations = () => isAddingRecommendations();
export const currentStrings = () => strings();
export const currentScrollResetToken = () => scrollResetToken();
export const isEntryFavored = (entry: MarketListEntry): boolean => {
  const override = optimisticFavorites()[entry.stableId];
  return override !== undefined ? override : entry.isFavored;
};
export const currentIndicator = (): GlobalMarketIndicator | null =>
  mode() === "host" ? hostIndicator() : MOCK_INDICATOR;

export function showsOnlyPerpetualMarkets(): boolean {
  const top = selectedTopTab();
  const sub = currentSubTab();
  return (
    top === "PERPETUAL" ||
    (top === "WATCHLIST" && sub === "PERPETUAL") ||
    (top === "STOCK" && sub === "PERPETUAL")
  );
}

export function showsMarketCapColumn(): boolean {
  return selectedTopTab() === "CRYPTO" && currentSubTab() === "ALL";
}

export function effectivePriceChangePeriod(): MarketPriceChangePeriod {
  if (showsOnlyPerpetualMarkets()) {
    return "TWENTY_FOUR_HOURS";
  }
  return displaySettings().priceChangePeriod;
}

export function entryChangeValue(entry: MarketListEntry): number | null {
  if (entry.kind === "perpetual") {
    return entry.change24h;
  }
  return effectivePriceChangePeriod() === "SEVEN_DAYS"
    ? (entry.change7d ?? entry.change24h)
    : entry.change24h;
}

export function currentBanners(): MarketBanner[] {
  if (mode() === "host") {
    return hostBanners();
  }
  const top = selectedTopTab();
  const placement =
    top === "CRYPTO"
      ? "market_crypto"
      : top === "PERPETUAL"
        ? "market_perps"
        : top === "STOCK"
          ? "market_stock"
          : null;
  if (!placement) return [];
  const dismissed = dismissedBannerIds();
  return MOCK_BANNERS.filter((b) => b.placement === placement && !dismissed.includes(b.id));
}

function computeMockList(): { entries: MarketListEntry[]; showingRecommendations: boolean } {
  const top = selectedTopTab();
  const sub = currentSubTab();
  const spots = mockSpotEntries();
  const perps = mockPerpsEntries();

  if (top === "INDICATOR") {
    return { entries: [], showingRecommendations: false };
  }

  let list: MarketListEntry[] = [];
  let showingRecommendations = false;

  if (top === "WATCHLIST") {
    if (sub === "PERPETUAL") {
      const favs = perps.filter((e) => e.isFavored);
      if (favs.length === 0) {
        showingRecommendations = true;
        list = perps.slice(0, 8);
      } else {
        list = favs;
      }
    } else {
      const favs = spots.filter((e) => e.isFavored);
      if (favs.length === 0) {
        showingRecommendations = true;
        list = spots.slice(0, 8);
      } else {
        list = favs;
      }
    }
  } else if (top === "CRYPTO") {
    switch (sub) {
      case "FAVORITE": {
        const favs = spots.filter((e) => e.isFavored);
        if (favs.length === 0) {
          showingRecommendations = true;
          list = spots.filter((e) => e.spotType === "CRYPTO").slice(0, 8);
        } else {
          list = favs;
        }
        break;
      }
      case "STOCKS":
        list = spots.filter((e) => e.spotType === "STOCK");
        break;
      case "TOP_GAINERS":
      case "TOP_LOSERS":
      case "TRENDING":
        list = spots.filter((e) => e.spotType === "CRYPTO");
        break;
      case "ALL":
      default:
        list = [...spots];
        break;
    }
  } else if (top === "PERPETUAL") {
    switch (sub) {
      case "FAVORITE": {
        const favs = perps.filter((e) => e.isFavored);
        if (favs.length === 0) {
          showingRecommendations = true;
          list = perps.slice(0, 8);
        } else {
          list = favs;
        }
        break;
      }
      case "STOCKS":
        list = perps.filter((e) => e.perpsCategory === "stocks");
        break;
      case "MEME":
        list = perps.filter((e) => e.perpsCategory === "memes");
        break;
      case "INDICES":
        list = perps.filter((e) => e.perpsCategory === "indices");
        break;
      case "COMMODITIES":
        list = perps.filter((e) => e.perpsCategory === "commodities");
        break;
      case "FOREX":
        list = perps.filter((e) => e.perpsCategory === "forex");
        break;
      case "TRENDING":
      case "TOP_GAINERS":
      case "TOP_LOSERS":
      default:
        list = [...perps];
        break;
    }
  } else if (top === "STOCK") {
    if (sub === "PERPETUAL") {
      list = perps.filter((e) => e.perpsCategory === "stocks");
    } else {
      list = spots.filter((e) => e.spotType === "STOCK");
    }
  }

  if (showingRecommendations) {
    return { entries: list, showingRecommendations: true };
  }

  const sort = sortState();
  const showMCap = showsMarketCapColumn();
  if (sort.column && sort.direction !== "DEFAULT") {
    const dir = sort.direction === "ASCENDING" ? 1 : -1;
    list = [...list].sort((a, b) => {
      switch (sort.column) {
        case "VOLUME": {
          const av = showMCap ? (a.marketCapValue ?? a.volumeValue) : a.volumeValue;
          const bv = showMCap ? (b.marketCapValue ?? b.volumeValue) : b.volumeValue;
          return (av - bv) * dir;
        }
        case "PRICE":
          return (a.priceValue - b.priceValue) * dir;
        case "CHANGE": {
          const ac = entryChangeValue(a) ?? -Infinity;
          const bc = entryChangeValue(b) ?? -Infinity;
          return (ac - bc) * dir;
        }
        case "SCORE": {
          const as = a.score ?? 0;
          const bs = b.score ?? 0;
          if (as !== bs) return (as - bs) * dir;
          return (a.volumeValue - b.volumeValue) * dir;
        }
        default:
          return 0;
      }
    });
  }

  return { entries: list, showingRecommendations: false };
}

export function currentEntries(): MarketListEntry[] {
  if (mode() === "host") {
    return hostEntries();
  }
  return computeMockList().entries;
}

export function isShowingRecommendations(): boolean {
  if (mode() === "host") {
    return hostIsShowingRecommendations();
  }
  return computeMockList().showingRecommendations;
}

export function selectTopTab(tab: MarketTopTab) {
  if (selectedTopTab() === tab) return;
  const sub = selectedSubTabs()[tab] ?? null;
  const nextSort = defaultSortState(tab, sub);
  if (mode() === "host") {
    pendingHostTarget = { topTab: tab, subTab: sub, expiresAt: Date.now() + 700 };
    const cached = hostTabCache.get(tabCacheKey(tab, sub, nextSort));
    const period = displaySettings().priceChangePeriod;
    const canApplyCached =
      cached !== undefined &&
      (tab === "INDICATOR" ||
        tab === "PERPETUAL" ||
        sub === "PERPETUAL" ||
        cached.period === period);

    if (canApplyCached) {
      const nextBanners = hostBannersByTab.get(tab) ?? cached.banners;
      batch(() => {
        selectedTopTab.set(tab);
        sortState.set(nextSort);
        hostEntries.set(cached.entries);
        hostBanners.set(nextBanners);
        hostIsShowingRecommendations.set(cached.isShowingRecommendations);
        hasLoadedLocalData.set(cached.hasLoadedLocalData);
        hasError.set(cached.hasError);
        isLoading.set(false);
        scrollResetToken.update((n) => n + 1);
      });
    } else if (tab === "INDICATOR" && hostIndicator() !== null && hostBannersByTab.has(tab)) {
      batch(() => {
        selectedTopTab.set(tab);
        sortState.set(nextSort);
        hostEntries.set([]);
        hostBanners.set(hostBannersByTab.get(tab) ?? []);
        hostIsShowingRecommendations.set(false);
        hasLoadedLocalData.set(true);
        hasError.set(false);
        isLoading.set(false);
        scrollResetToken.update((n) => n + 1);
      });
    }
    // On cache miss, avoid partial optimistic tab flip (prevents banner/list 2-frame jump);
    // host pushes full state in one atomic frame.
    safeHostPost("market.selectTopTab", { topTab: tab });
    return;
  }

  batch(() => {
    selectedTopTab.set(tab);
    sortState.set(nextSort);
    scrollResetToken.update((n) => n + 1);
  });
  safeHostPost("market.selectTopTab", { topTab: tab });
}

export function selectSubTab(subTab: MarketSubTab) {
  const top = selectedTopTab();
  if (selectedSubTabs()[top] === subTab) return;
  const nextSort = defaultSortState(top, subTab);
  if (mode() === "host") {
    pendingHostTarget = { topTab: top, subTab, expiresAt: Date.now() + 700 };
    const cached = hostTabCache.get(tabCacheKey(top, subTab, nextSort));
    const period = displaySettings().priceChangePeriod;
    const canApplyCached =
      cached !== undefined &&
      (top === "PERPETUAL" || subTab === "PERPETUAL" || cached.period === period);

    if (canApplyCached) {
      batch(() => {
        selectedSubTabs.update((prev) => ({ ...prev, [top]: subTab }));
        sortState.set(nextSort);
        hostEntries.set(cached.entries);
        hostBanners.set(hostBannersByTab.get(top) ?? cached.banners);
        hostIsShowingRecommendations.set(cached.isShowingRecommendations);
        hasLoadedLocalData.set(cached.hasLoadedLocalData);
        hasError.set(cached.hasError);
        isLoading.set(false);
        scrollResetToken.update((n) => n + 1);
      });
    }
    safeHostPost("market.selectSubTab", { topTab: top, subTab });
    return;
  }

  batch(() => {
    selectedSubTabs.update((prev) => ({ ...prev, [top]: subTab }));
    sortState.set(nextSort);
    scrollResetToken.update((n) => n + 1);
  });
  safeHostPost("market.selectSubTab", { topTab: top, subTab });
}

export function toggleSort(column: MarketSortColumn) {
  const top = selectedTopTab();
  const sub = currentSubTab();
  const fallback = defaultSortState(top, sub);
  const next = nextSortState(sortState(), column, fallback);
  if (mode() === "host") {
    const cached = hostTabCache.get(tabCacheKey(top, sub, next));
    const period = displaySettings().priceChangePeriod;
    const canApplyCached =
      cached !== undefined &&
      (top === "PERPETUAL" || sub === "PERPETUAL" || cached.period === period);
    if (canApplyCached) {
      batch(() => {
        sortState.set(next);
        hostEntries.set(cached.entries);
        hostIsShowingRecommendations.set(cached.isShowingRecommendations);
        scrollResetToken.update((n) => n + 1);
      });
    }
    safeHostPost("market.sort", { column });
    return;
  }
  batch(() => {
    sortState.set(next);
    scrollResetToken.update((n) => n + 1);
  });
  safeHostPost("market.sort", { column });
}

export function toggleFavorite(entry: MarketListEntry) {
  if (mode() === "host") {
    if (pendingFavoriteIds.has(entry.stableId)) return;
    const nextFavored = !isEntryFavored(entry);
    pendingFavoriteIds.add(entry.stableId);
    optimisticFavorites.update((prev) => ({ ...prev, [entry.stableId]: nextFavored }));
    invalidateFavoriteTabCaches();
    updateCachedEntryFavorite(entry.stableId, nextFavored);
    setTimeout(() => {
      pendingFavoriteIds.delete(entry.stableId);
      optimisticFavorites.update((prev) => {
        if (!(entry.stableId in prev)) return prev;
        const copy = { ...prev };
        delete copy[entry.stableId];
        return copy;
      });
    }, 2500);
    safeHostPost("market.toggleFavorite", {
      kind: entry.kind,
      stableId: entry.stableId,
      favoriteId: entry.favoriteId,
      targetFavored: nextFavored,
    });
    return;
  }
  const nextFavored = !entry.isFavored;
  if (entry.kind === "spot") {
    mockSpotEntries.update((list) =>
      list.map((item) =>
        item.stableId === entry.stableId ? { ...item, isFavored: nextFavored } : item,
      ),
    );
  } else {
    mockPerpsEntries.update((list) =>
      list.map((item) =>
        item.stableId === entry.stableId ? { ...item, isFavored: nextFavored } : item,
      ),
    );
  }
  showToast(nextFavored ? `Added ${entry.symbol} to Watchlist` : `Removed ${entry.symbol}`);
}

export function addRecommendations(entries: MarketListEntry[]) {
  if (entries.length === 0) return;
  if (mode() === "host") {
    invalidateFavoriteTabCaches();
    for (const e of entries) {
      updateCachedEntryFavorite(e.stableId, true);
    }
    safeHostPost("market.addRecommendations", {
      items: entries.map((e) => ({ kind: e.kind, stableId: e.stableId, favoriteId: e.favoriteId })),
    });
    return;
  }
  const ids = new Set(entries.map((e) => e.stableId));
  batch(() => {
    mockSpotEntries.update((list) =>
      list.map((item) => (ids.has(item.stableId) ? { ...item, isFavored: true } : item)),
    );
    mockPerpsEntries.update((list) =>
      list.map((item) => (ids.has(item.stableId) ? { ...item, isFavored: true } : item)),
    );
  });
  showToast(`Added ${entries.length} markets to Watchlist`);
}

export function applyDisplaySettings(settings: MarketDisplaySettings) {
  displaySettings.set(settings);
  safeHostPost("market.applyDisplaySettings", settings);
}

export function openEntry(entry: MarketListEntry) {
  safeHostPost("market.openEntry", {
    kind: entry.kind,
    stableId: entry.stableId,
    favoriteId: entry.favoriteId,
    symbol: entry.symbol,
    topTab: selectedTopTab(),
  });
  if (mode() === "mock") {
    showToast(`Open ${entry.symbol} (${entry.kind})`);
  }
}

export function clickBanner(banner: MarketBanner) {
  safeHostPost("market.bannerClick", {
    id: banner.id,
    placement: banner.placement,
    trackingKey: banner.trackingKey ?? "",
    actionUrl: banner.actionUrl,
  });
  if (mode() === "mock") {
    showToast(`Banner: ${banner.title}`);
  }
}

export function clickBannerAction(banner: MarketBanner, action: MarketBannerAction) {
  safeHostPost("market.bannerAction", {
    bannerId: banner.id,
    placement: banner.placement,
    trackingKey: banner.trackingKey ?? "",
    actionId: action.id,
    actionUrl: action.actionUrl,
  });
  if (mode() === "mock") {
    showToast(`Action: ${action.label}`);
  }
}

export function closeBanner(banner: MarketBanner) {
  if (mode() === "mock") {
    dismissedBannerIds.update((ids) => (ids.includes(banner.id) ? ids : [...ids, banner.id]));
  } else {
    removeBannerFromCaches(banner.id);
  }
  safeHostPost("market.bannerClose", { id: banner.id, placement: banner.placement });
}

export function triggerRefresh() {
  refreshing.set(true);
  safeHostPost("market.refresh", { topTab: selectedTopTab(), subTab: currentSubTab() });
  if (mode() === "mock") {
    setTimeout(() => {
      refreshing.set(false);
    }, 450);
  }
}

function safeHostPost(name: string, payload: unknown) {
  try {
    host.post(name, payload);
  } catch {
    // Running standalone in `nsh run` without host channel configured
  }
}

// Listen for host updates (Phase 2 & theme sync)
host.on<{ scheme?: "light" | "dark" | "system"; quoteColorReversed?: boolean }>(
  "market.theme",
  (payload) => {
    if (payload?.scheme) {
      applyHostTheme(payload.scheme);
    }
    if (typeof payload?.quoteColorReversed === "boolean") {
      displaySettings.update((prev) => ({
        ...prev,
        quoteColorReversed: payload.quoteColorReversed as boolean,
      }));
    }
  },
);

host.on<Partial<MarketStrings>>("market.strings", (patch) => {
  if (!patch) return;
  strings.update((prev) => ({ ...prev, ...patch }));
});

host.on<Partial<MarketUiState>>("market.state", (patch) => {
  if (!patch) return;

  // Always ingest bannersByTab even if a stale periodic state packet is ignored below
  if (patch.bannersByTab) {
    for (const [tabKey, list] of Object.entries(patch.bannersByTab)) {
      if (Array.isArray(list)) {
        hostBannersByTab.set(tabKey as MarketTopTab, list);
      }
    }
  }

  const nextTopTab = patch.selectedTopTab ?? selectedTopTab();
  const nextSubTabs = patch.selectedSubTabs ?? selectedSubTabs();
  const nextSubTab = nextSubTabs[nextTopTab] ?? null;

  // Drop out-of-date periodic refresh packets while a user-initiated tab switch is in flight
  if (pendingHostTarget) {
    if (Date.now() > pendingHostTarget.expiresAt) {
      pendingHostTarget = null;
    } else if (
      nextTopTab !== pendingHostTarget.topTab ||
      (pendingHostTarget.subTab !== null && nextSubTab !== pendingHostTarget.subTab)
    ) {
      return;
    } else {
      pendingHostTarget = null;
    }
  }

  const prevTopTab = selectedTopTab();
  const prevSubTab = currentSubTab();
  const prevSort = sortState();
  const nextSort = patch.sortState ?? prevSort;
  const nextPeriod = patch.displaySettings?.priceChangePeriod ?? displaySettings().priceChangePeriod;
  const shouldResetScroll =
    nextTopTab !== prevTopTab ||
    nextSubTab !== prevSubTab ||
    nextSort.column !== prevSort.column ||
    nextSort.direction !== prevSort.direction;

  if (patch.banners) {
    hostBannersByTab.set(nextTopTab, patch.banners);
  }
  if (patch.entries) {
    hostTabCache.set(tabCacheKey(nextTopTab, nextSubTab, nextSort), {
      entries: patch.entries,
      banners: patch.banners ?? hostBannersByTab.get(nextTopTab) ?? hostBanners(),
      isShowingRecommendations:
        typeof patch.isShowingRecommendations === "boolean"
          ? patch.isShowingRecommendations
          : hostIsShowingRecommendations(),
      hasLoadedLocalData:
        typeof patch.hasLoadedLocalData === "boolean"
          ? patch.hasLoadedLocalData
          : hasLoadedLocalData(),
      hasError: typeof patch.hasError === "boolean" ? patch.hasError : hasError(),
      period: nextPeriod,
    });
  }

  pendingFavoriteIds.clear();
  batch(() => {
    if (Object.keys(optimisticFavorites()).length > 0) {
      optimisticFavorites.set({});
    }
    if (patch.mode) mode.set(patch.mode);
    if (patch.selectedTopTab) selectedTopTab.set(patch.selectedTopTab);
    if (patch.selectedSubTabs) selectedSubTabs.set(patch.selectedSubTabs);
    if (patch.entries) hostEntries.set(patch.entries);
    if (patch.banners) {
      hostBanners.set(patch.banners);
    } else if (patch.selectedTopTab && hostBannersByTab.has(patch.selectedTopTab)) {
      hostBanners.set(hostBannersByTab.get(patch.selectedTopTab) ?? []);
    }
    if (patch.displaySettings) displaySettings.set(patch.displaySettings);
    if (patch.sortState) sortState.set(patch.sortState);
    if (patch.indicator !== undefined) hostIndicator.set(patch.indicator);
    if (typeof patch.isLoading === "boolean") isLoading.set(patch.isLoading);
    if (typeof patch.hasLoadedLocalData === "boolean") hasLoadedLocalData.set(patch.hasLoadedLocalData);
    if (typeof patch.hasError === "boolean") hasError.set(patch.hasError);
    if (typeof patch.isShowingRecommendations === "boolean") {
      hostIsShowingRecommendations.set(patch.isShowingRecommendations);
    }
    if (typeof patch.isAddingRecommendations === "boolean") {
      isAddingRecommendations.set(patch.isAddingRecommendations);
    }
    if (patch.strings) {
      strings.update((prev) => ({ ...prev, ...patch.strings }));
    }
    if (shouldResetScroll) {
      scrollResetToken.update((n) => n + 1);
    }
    refreshing.set(false);
  });
});

host.on("tab.focus", () => {
  safeHostPost("market.refresh", { topTab: selectedTopTab(), subTab: currentSubTab() });
});

// Signal host that the TSX view has mounted and listeners are ready
safeHostPost("market.ready", { version: 1, mode: mode() });
