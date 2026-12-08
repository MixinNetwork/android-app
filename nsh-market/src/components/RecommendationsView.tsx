import { effect, signal, Text, View } from "nsh";
import {
  addRecommendations,
  currentDisplaySettings,
  currentEntries,
  currentIsAddingRecommendations,
  currentStrings,
} from "../store";
import { quoteColor, useColors } from "../theme";
import { formatPercent, type MarketListEntry } from "../types";
import { CheckCircleIcon, TokenAvatar } from "./Icons";

export function RecommendationsView() {
  const recommendations = () => currentEntries().slice(0, 8);
  const selectedIds = signal<string[]>([]);
  let lastIdsKey = "";

  effect(() => {
    const ids = recommendations().map((e) => e.stableId);
    const key = ids.join("|");
    if (key !== lastIdsKey) {
      lastIdsKey = key;
      selectedIds.set(ids);
    }
  });

  const isSelected = (id: string) => selectedIds().includes(id);
  const toggleId = (id: string) => {
    selectedIds.update((list) =>
      list.includes(id) ? list.filter((item) => item !== id) : [...list, id],
    );
  };

  const pairs = () => {
    const items = recommendations();
    const rows: MarketListEntry[][] = [];
    for (let i = 0; i < items.length; i += 2) {
      rows.push(items.slice(i, i + 2));
    }
    return rows;
  };

  const canSubmit = () => selectedIds().length > 0 && !currentIsAddingRecommendations();

  return (
    <View
      style={{
        paddingHorizontal: 10,
        paddingTop: 12,
        paddingBottom: 16,
        gap: 10,
      }}
    >
      <Each of={pairs()} key={(row) => row.map((e) => e.stableId).join("|")}>
        {(row) => (
          <View style={{ flexDirection: "row", gap: 10 }}>
            <Each of={row()} key={(entry) => entry.stableId}>
              {(entry) => {
                const selected = () => isSelected(entry().stableId);
                const isPerps = () => entry().kind === "perpetual";
                const subtitle = () =>
                  entry().recommendationSubtitle ??
                  (isPerps()
                    ? (entry().changeText ?? formatPercent(entry().change24h))
                    : (entry().marketCapText ?? entry().volumeText));
                const subtitleColor = () =>
                  isPerps()
                    ? quoteColor(
                        entry().change24h,
                        currentDisplaySettings().quoteColorReversed,
                        useColors(),
                      )
                    : useColors().textAssist;

                return (
                  <View
                    role="button"
                    onPress={() => toggleId(entry().stableId)}
                    activeStyle={{ opacity: 0.8 }}
                    style={{
                      flex: 1,
                      flexDirection: "row",
                      alignItems: "center",
                      borderRadius: 8,
                      borderWidth: 1,
                      borderColor: useColors().borderColor,
                      backgroundColor: useColors().background,
                      paddingVertical: 12,
                      paddingLeft: 12,
                      paddingRight: 6,
                      gap: 10,
                    }}
                  >
                    <TokenAvatar
                      symbol={entry().symbol}
                      iconUrl={entry().iconUrl}
                      color={entry().avatarColor}
                      size={24}
                    />
                    <View style={{ flex: 1, gap: 4 }}>
                      <View style={{ flexDirection: "row", alignItems: "center", gap: 4 }}>
                        <Text
                          style={{
                            fontSize: 14,
                            lineHeight: 16,
                            fontWeight: "400",
                            color: useColors().textPrimary,
                            numberOfLines: 1,
                          }}
                        >
                          {entry().symbol}
                        </Text>
                        <If when={isPerps() && entry().leverage}>
                          {(lev) => (
                            <View
                              style={{
                                borderRadius: 4,
                                backgroundColor: useColors().marketBadgeBackground,
                                paddingHorizontal: 3,
                                paddingVertical: 1,
                              }}
                            >
                              <Text
                                style={{
                                  fontSize: 10,
                                  color: useColors().textAssist,
                                }}
                              >
                                {`${lev()}x`}
                              </Text>
                            </View>
                          )}
                        </If>
                      </View>
                      <Text
                        style={{
                          fontSize: 12,
                          lineHeight: 14,
                          color: subtitleColor(),
                          numberOfLines: 1,
                        }}
                      >
                        {subtitle()}
                      </Text>
                    </View>
                    <CheckCircleIcon checked={selected()} size={30} />
                  </View>
                );
              }}
            </Each>
            <If when={row().length === 1}>
              <View style={{ flex: 1 }} />
            </If>
          </View>
        )}
      </Each>

      <View style={{ alignItems: "center", paddingTop: 16 }}>
        <View
          role="button"
          onPress={() => {
            if (!canSubmit()) return;
            const picked = recommendations().filter((e) => selectedIds().includes(e.stableId));
            addRecommendations(picked);
          }}
          activeStyle={{ opacity: 0.82 }}
          style={{
            height: 42,
            paddingHorizontal: 44,
            borderRadius: 999,
            alignItems: "center",
            justifyContent: "center",
            backgroundColor: canSubmit() ? useColors().accent : useColors().backgroundGray,
          }}
        >
          <Text
            style={{
              fontSize: 16,
              fontWeight: "400",
              color: canSubmit() ? "#FFFFFF" : useColors().textAssist,
            }}
          >
            {currentStrings().addToWatchlist}
          </Text>
        </View>
      </View>
    </View>
  );
}
