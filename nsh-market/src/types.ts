export type MarketTopTab = "WATCHLIST" | "CRYPTO" | "PERPETUAL" | "STOCK" | "INDICATOR";

export type MarketSubTab =
  | "FAVORITE"
  | "TRENDING"
  | "STOCKS"
  | "TOP_GAINERS"
  | "TOP_LOSERS"
  | "ALL"
  | "CRYPTO"
  | "PERPETUAL"
  | "INDICES"
  | "COMMODITIES"
  | "FOREX"
  | "MEME";

export type MarketPriceChangePeriod = "TWENTY_FOUR_HOURS" | "SEVEN_DAYS";

export type MarketSortColumn = "VOLUME" | "PRICE" | "CHANGE" | "SCORE";

export type MarketSortDirection = "DEFAULT" | "ASCENDING" | "DESCENDING";

export interface MarketSortState {
  column: MarketSortColumn | null;
  direction: MarketSortDirection;
}

export interface MarketDisplaySettings {
  quoteColorReversed: boolean;
  priceChangePeriod: MarketPriceChangePeriod;
}

export interface MarketBannerAction {
  id: string;
  label: string;
  actionUrl: string;
}

export interface MarketBanner {
  id: string;
  placement: string;
  title: string;
  subtitle: string;
  iconUrl?: string;
  trackingKey?: string;
  accentColor?: string;
  actionUrl?: string;
  action?: MarketBannerAction;
  canClose?: boolean;
}

export interface MarketListEntry {
  kind: "spot" | "perpetual";
  stableId: string;
  favoriteId: string;
  symbol: string;
  name: string;
  iconUrl?: string;
  avatarColor?: string;
  isFavored: boolean;
  /** Formatted price text (e.g. "$94,250.40") */
  priceText: string;
  /** Raw numeric price for sorting in mock mode */
  priceValue: number;
  /** Formatted volume text (e.g. "$42.6B") */
  volumeText: string;
  volumeValue: number;
  /** Formatted market cap text (e.g. "$1.86T") */
  marketCapText?: string;
  marketCapValue?: number;
  marketCapRank?: string;
  /** Optional host-formatted row subtitle (e.g. "Vol $1.2B" or "$1.86T") */
  subtitleText?: string;
  /** Optional host-formatted recommendation card subtitle */
  recommendationSubtitle?: string;
  /** 24h change percentage (e.g. 3.42 means +3.42%) */
  change24h: number | null;
  /** 7d change percentage (spot only) */
  change7d?: number | null;
  /** Optional host-formatted change percentage text (e.g. "+3.42%") */
  changeText?: string;
  /** Sparkline points (normalized or raw prices) for mock/canvas rendering */
  sparkline24h?: number[];
  sparkline7d?: number[];
  /** Optional remote sparkline image URL (Phase 2 real host data) */
  sparklineUrl?: string;
  /** Optional host cache key matching native Coil sparkline cache */
  sparklineCacheKey?: string;
  /** Perpetual leverage (e.g. 20 -> "20x") */
  leverage?: number;
  /** Perpetual category for filtering in mock mode */
  perpsCategory?: "crypto" | "stocks" | "memes" | "indices" | "commodities" | "forex";
  /** Spot type */
  spotType?: "CRYPTO" | "STOCK";
  /** Score for trending perps default ordering */
  score?: number;
}

export interface GlobalMarketIndicator {
  marketCapText: string;
  marketCapChangePercent: number | null;
  marketCapChangeText?: string;
  volume24hText: string;
  volume24hChangePercent: number | null;
  volume24hChangeText?: string;
  btcDominancePercent: number;
  btcDominanceText?: string;
  otherDominanceText?: string;
}

export interface MarketStrings {
  topWatchlist: string;
  topCrypto: string;
  topPerpetual: string;
  topStock: string;
  topIndicator: string;
  subFavorite: string;
  subTrending: string;
  subStocks: string;
  subTopGainers: string;
  subTopLosers: string;
  subAll: string;
  subCrypto: string;
  subPerpetual: string;
  subIndices: string;
  subCommodities: string;
  subForex: string;
  subMeme: string;
  marketCap: string;
  vol: string;
  price: string;
  period24hShort: string;
  period7dShort: string;
  period24hLong: string;
  period7dLong: string;
  addToWatchlist: string;
  globalMarketCap: string;
  volume24h: string;
  bitcoinDominance: string;
  other: string;
  networkError: string;
  watchlistEmpty: string;
  noMarkets: string;
  loading: string;
  marketDisplay: string;
  quoteColor: string;
  greenUpRedDown: string;
  redUpGreenDown: string;
  priceChange: string;
}

export const DEFAULT_MARKET_STRINGS: MarketStrings = {
  topWatchlist: "Watchlist",
  topCrypto: "Crypto",
  topPerpetual: "Perpetual",
  topStock: "Stocks",
  topIndicator: "Indicator",
  subFavorite: "Watchlist",
  subTrending: "Trending",
  subStocks: "Stocks",
  subTopGainers: "Top Gainers",
  subTopLosers: "Top Losers",
  subAll: "All",
  subCrypto: "Crypto",
  subPerpetual: "Perpetual",
  subIndices: "Indices",
  subCommodities: "Commodities",
  subForex: "Forex",
  subMeme: "Meme",
  marketCap: "Market Cap",
  vol: "Vol",
  price: "Price",
  period24hShort: "24h",
  period7dShort: "7d",
  period24hLong: "24 Hours",
  period7dLong: "7 Days",
  addToWatchlist: "Add to Watchlist",
  globalMarketCap: "Global Market Cap",
  volume24h: "24h Volume",
  bitcoinDominance: "Bitcoin Dominance",
  other: "OTHER",
  networkError: "Network error",
  watchlistEmpty: "Your watchlist is empty",
  noMarkets: "No Markets",
  loading: "Loading...",
  marketDisplay: "Market Display",
  quoteColor: "Quote Color",
  greenUpRedDown: "Green Up, Red Down",
  redUpGreenDown: "Red Up, Green Down",
  priceChange: "Price Change",
};

export interface MarketUiState {
  mode: "mock" | "host";
  selectedTopTab: MarketTopTab;
  selectedSubTabs: Record<MarketTopTab, MarketSubTab | null>;
  entries: MarketListEntry[];
  banners: MarketBanner[];
  bannersByTab?: Partial<Record<MarketTopTab, MarketBanner[]>>;
  displaySettings: MarketDisplaySettings;
  sortState: MarketSortState;
  indicator: GlobalMarketIndicator | null;
  isLoading: boolean;
  hasLoadedLocalData: boolean;
  hasError: boolean;
  isShowingRecommendations: boolean;
  isAddingRecommendations: boolean;
  strings?: Partial<MarketStrings>;
}

export const TOP_TABS: MarketTopTab[] = ["WATCHLIST", "CRYPTO", "PERPETUAL", "STOCK", "INDICATOR"];

export function subTabsForTopTab(topTab: MarketTopTab): MarketSubTab[] {
  switch (topTab) {
    case "WATCHLIST":
      return ["CRYPTO", "PERPETUAL"];
    case "CRYPTO":
      return ["FAVORITE", "TRENDING", "STOCKS", "TOP_GAINERS", "TOP_LOSERS", "ALL"];
    case "PERPETUAL":
      return [
        "FAVORITE",
        "TRENDING",
        "STOCKS",
        "TOP_GAINERS",
        "TOP_LOSERS",
        "MEME",
        "INDICES",
        "COMMODITIES",
        "FOREX",
      ];
    case "STOCK":
      return ["CRYPTO", "PERPETUAL"];
    case "INDICATOR":
      return [];
  }
}

export function defaultSubTabs(): Record<MarketTopTab, MarketSubTab | null> {
  return {
    WATCHLIST: "CRYPTO",
    CRYPTO: "TRENDING",
    PERPETUAL: "TRENDING",
    STOCK: "CRYPTO",
    INDICATOR: null,
  };
}

export function defaultSortState(topTab: MarketTopTab, subTab: MarketSubTab | null): MarketSortState {
  if (subTab === "TOP_GAINERS") {
    return { column: "CHANGE", direction: "DESCENDING" };
  }
  if (subTab === "TOP_LOSERS") {
    return { column: "CHANGE", direction: "ASCENDING" };
  }
  if (topTab === "CRYPTO" && subTab === "ALL") {
    return { column: "VOLUME", direction: "DESCENDING" };
  }
  if (topTab === "PERPETUAL" && subTab === "TRENDING") {
    return { column: "SCORE", direction: "DESCENDING" };
  }
  if (topTab === "STOCK" && subTab === "PERPETUAL") {
    return { column: "VOLUME", direction: "DESCENDING" };
  }
  if (
    topTab === "PERPETUAL" &&
    (subTab === "STOCKS" ||
      subTab === "MEME" ||
      subTab === "INDICES" ||
      subTab === "COMMODITIES" ||
      subTab === "FOREX")
  ) {
    return { column: "VOLUME", direction: "DESCENDING" };
  }
  return { column: null, direction: "DEFAULT" };
}

export function nextSortState(
  current: MarketSortState,
  selectedColumn: MarketSortColumn,
  fallback: MarketSortState,
): MarketSortState {
  if (
    current.column === fallback.column &&
    current.direction === fallback.direction &&
    current.column === selectedColumn
  ) {
    return {
      column: selectedColumn,
      direction: current.direction === "ASCENDING" ? "DESCENDING" : "ASCENDING",
    };
  }
  if (current.column !== selectedColumn) {
    return { column: selectedColumn, direction: "DESCENDING" };
  }
  switch (current.direction) {
    case "DEFAULT":
      return { column: selectedColumn, direction: "DESCENDING" };
    case "DESCENDING":
      return { column: selectedColumn, direction: "ASCENDING" };
    case "ASCENDING":
      return fallback;
  }
}

export function topTabLabel(
  tab: MarketTopTab,
  strings: MarketStrings = DEFAULT_MARKET_STRINGS,
): string {
  switch (tab) {
    case "WATCHLIST":
      return strings.topWatchlist;
    case "CRYPTO":
      return strings.topCrypto;
    case "PERPETUAL":
      return strings.topPerpetual;
    case "STOCK":
      return strings.topStock;
    case "INDICATOR":
      return strings.topIndicator;
  }
}

export function subTabLabel(
  tab: MarketSubTab,
  strings: MarketStrings = DEFAULT_MARKET_STRINGS,
): string {
  switch (tab) {
    case "FAVORITE":
      return strings.subFavorite;
    case "TRENDING":
      return strings.subTrending;
    case "STOCKS":
      return strings.subStocks;
    case "TOP_GAINERS":
      return strings.subTopGainers;
    case "TOP_LOSERS":
      return strings.subTopLosers;
    case "ALL":
      return strings.subAll;
    case "CRYPTO":
      return strings.subCrypto;
    case "PERPETUAL":
      return strings.subPerpetual;
    case "INDICES":
      return strings.subIndices;
    case "COMMODITIES":
      return strings.subCommodities;
    case "FOREX":
      return strings.subForex;
    case "MEME":
      return strings.subMeme;
  }
}

export function periodShortLabel(
  period: MarketPriceChangePeriod,
  strings: MarketStrings = DEFAULT_MARKET_STRINGS,
): string {
  return period === "TWENTY_FOUR_HOURS" ? strings.period24hShort : strings.period7dShort;
}

export function periodLongLabel(
  period: MarketPriceChangePeriod,
  strings: MarketStrings = DEFAULT_MARKET_STRINGS,
): string {
  return period === "TWENTY_FOUR_HOURS" ? strings.period24hLong : strings.period7dLong;
}

export function formatPercent(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) {
    return "--";
  }
  const prefix = value > 0 ? "+" : "";
  return `${prefix}${value.toFixed(2)}%`;
}
