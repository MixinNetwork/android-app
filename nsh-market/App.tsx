import { effect, List, mount, Overlay, Text, View, type ListRef } from "nsh";
import { BannerSection } from "./src/components/BannerCarousel";
import { DisplaySettingsModal } from "./src/components/DisplaySettingsModal";
import { IndicatorView } from "./src/components/IndicatorView";
import { MarketRow } from "./src/components/MarketRows";
import { MarketListHeader, SubTabs, TopTabs } from "./src/components/MarketTabs";
import { RecommendationsView } from "./src/components/RecommendationsView";
import {
  currentEntries,
  currentHasError,
  currentHasLoadedLocalData,
  currentIsLoading,
  currentScrollResetToken,
  currentStrings,
  currentToast,
  currentTopTab,
  isShowingRecommendations,
} from "./src/store";
import { useColors } from "./src/theme";
import type { MarketListEntry } from "./src/types";

type MarketListItem =
  | { kind: "stickyHeader"; id: string }
  | { kind: "entry"; id: string; entry: MarketListEntry };

function MarketApp() {
  let listRef: ListRef | null = null;
  let lastResetToken = currentScrollResetToken();

  effect(() => {
    const token = currentScrollResetToken();
    if (token !== lastResetToken) {
      lastResetToken = token;
      listRef?.scrollToOffset({ offset: 0, animated: false });
    }
  });

  const showsMarketLoading = () =>
    currentIsLoading() && currentHasLoadedLocalData() && currentEntries().length === 0;

  const showsEmptyState = () =>
    currentTopTab() !== "INDICATOR" &&
    !showsMarketLoading() &&
    !isShowingRecommendations() &&
    currentEntries().length === 0 &&
    currentHasLoadedLocalData();

  const showsRows = () =>
    currentTopTab() !== "INDICATOR" &&
    !showsMarketLoading() &&
    !isShowingRecommendations() &&
    currentEntries().length > 0;

  const listItems = (): MarketListItem[] => {
    if (currentTopTab() === "INDICATOR") {
      return [];
    }
    const items: MarketListItem[] = [{ kind: "stickyHeader", id: "__sticky_header__" }];
    if (showsRows()) {
      for (const entry of currentEntries()) {
        items.push({ kind: "entry", id: entry.stableId, entry });
      }
    }
    return items;
  };

  const stickyIndices = (): number[] => (currentTopTab() === "INDICATOR" ? [] : [0]);

  return (
    <View
      style={{
        flex: 1,
        backgroundColor: useColors().background,
      }}
    >
      {/* Top category chips pinned directly below the native Markets toolbar */}
      <View
        style={{
          backgroundColor: useColors().background,
        }}
      >
        <TopTabs />
      </View>

      {/* Virtualized market list watched by Android host (`market.scroll`) */}
      <List
        ref={(node) => {
          listRef = node;
        }}
        nativeID="market.scroll"
        testID="market.scroll"
        each={listItems()}
        keyExtractor={(item) => item.id}
        estimatedItemSize={64}
        stickyHeaderIndices={stickyIndices()}
        scrollbar={false}
        header={() => <BannerSection />}
        footer={() => (
          <View
            style={{
              paddingBottom: "calc(env(safe-area-inset-bottom) + 16px)",
              backgroundColor: useColors().background,
            }}
          >
            <If when={currentTopTab() === "INDICATOR"}>
              <IndicatorView />
            </If>
            <If when={currentTopTab() !== "INDICATOR" && showsMarketLoading()}>
              <View
                style={{
                  paddingVertical: 100,
                  alignItems: "center",
                  justifyContent: "center",
                }}
              >
                <Text style={{ fontSize: 14, color: useColors().textAssist }}>
                  {currentStrings().loading}
                </Text>
              </View>
            </If>
            <If when={currentTopTab() !== "INDICATOR" && !showsMarketLoading() && isShowingRecommendations()}>
              <RecommendationsView />
            </If>
            <If when={showsEmptyState()}>
              <View
                style={{
                  paddingVertical: 100,
                  alignItems: "center",
                  justifyContent: "center",
                }}
              >
                <Text style={{ fontSize: 14, color: useColors().textAssist }}>
                  {currentHasError()
                    ? currentStrings().networkError
                    : currentTopTab() === "WATCHLIST"
                      ? currentStrings().watchlistEmpty
                      : currentStrings().noMarkets}
                </Text>
              </View>
            </If>
          </View>
        )}
        style={{
          flex: 1,
          backgroundColor: useColors().background,
        }}
      >
        {(item) => (
          <If
            when={item().kind === "stickyHeader"}
            else={
              <If when={item().kind === "entry"}>
                <MarketRow entry={(item() as { kind: "entry"; id: string; entry: MarketListEntry }).entry} />
              </If>
            }
          >
            <View
              style={{
                backgroundColor: useColors().background,
                paddingTop: 16,
              }}
            >
              <SubTabs />
              <If when={showsRows()}>
                <View style={{ paddingTop: 8 }}>
                  <MarketListHeader />
                </View>
              </If>
            </View>
          </If>
        )}
      </List>

      {/* Market Display Settings bottom sheet */}
      <DisplaySettingsModal />

      {/* Lightweight toast feedback for mock mode */}
      <If when={currentToast()}>
        {(msg) => (
          <Overlay
            style={{
              position: "absolute",
              right: 24,
              bottom: "calc(env(safe-area-inset-bottom) + 28px)",
              left: 24,
              alignItems: "center",
              pointerEvents: "none",
            }}
          >
            <View
              style={{
                paddingHorizontal: 16,
                paddingVertical: 10,
                borderRadius: 999,
                backgroundColor: "rgba(0, 0, 0, 0.80)",
              }}
            >
              <Text style={{ fontSize: 13, color: "#FFFFFF" }}>{msg()}</Text>
            </View>
          </Overlay>
        )}
      </If>
    </View>
  );
}

mount(MarketApp);
