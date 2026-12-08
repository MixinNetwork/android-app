import { Text, View } from "nsh";
import {
  currentDisplaySettings,
  currentIndicator,
  currentIsLoading,
  currentStrings,
} from "../store";
import { quoteColor, useColors } from "../theme";
import { formatPercent } from "../types";

export function IndicatorView() {
  const reversed = () => currentDisplaySettings().quoteColorReversed;

  return (
    <If
      when={currentIndicator()}
      else={
        <View style={{ paddingVertical: 80, alignItems: "center", justifyContent: "center" }}>
          <Text style={{ fontSize: 14, color: useColors().textAssist }}>
            {currentIsLoading() ? currentStrings().loading : currentStrings().noMarkets}
          </Text>
        </View>
      }
    >
      {(indicator) => {
        const btcPct = () => Math.max(0, Math.min(100, indicator().btcDominancePercent));
        const otherPct = () => Math.max(0, 100 - btcPct());
        return (
          <View style={{ paddingHorizontal: 10, paddingVertical: 10, gap: 10 }}>
            {/* Global Market Cap & 24h Volume Card */}
            <View
              style={{
                borderRadius: 8,
                borderWidth: 1,
                borderColor: useColors().borderPrimary,
                backgroundColor: useColors().background,
                paddingHorizontal: 16,
                paddingVertical: 16,
                flexDirection: "row",
              }}
            >
              <View style={{ flex: 1, alignItems: "flex-start" }}>
                <Text style={{ fontSize: 14, color: useColors().textAssist }}>
                  {currentStrings().globalMarketCap}
                </Text>
                <Text
                  style={{
                    marginTop: 8,
                    fontSize: 22,
                    fontWeight: "500",
                    color: useColors().textPrimary,
                  }}
                >
                  {indicator().marketCapText}
                </Text>
                <Text
                  style={{
                    marginTop: 4,
                    fontSize: 14,
                    fontWeight: "500",
                    color: quoteColor(indicator().marketCapChangePercent, reversed(), useColors()),
                  }}
                >
                  {indicator().marketCapChangeText ?? formatPercent(indicator().marketCapChangePercent)}
                </Text>
              </View>

              <View style={{ flex: 1, alignItems: "flex-end" }}>
                <Text style={{ fontSize: 14, color: useColors().textAssist }}>
                  {currentStrings().volume24h}
                </Text>
                <Text
                  style={{
                    marginTop: 8,
                    fontSize: 22,
                    fontWeight: "500",
                    color: useColors().textPrimary,
                  }}
                >
                  {indicator().volume24hText}
                </Text>
                <Text
                  style={{
                    marginTop: 4,
                    fontSize: 14,
                    fontWeight: "500",
                    color: quoteColor(indicator().volume24hChangePercent, reversed(), useColors()),
                  }}
                >
                  {indicator().volume24hChangeText ?? formatPercent(indicator().volume24hChangePercent)}
                </Text>
              </View>
            </View>

            {/* Bitcoin Dominance Card */}
            <View
              style={{
                borderRadius: 8,
                borderWidth: 1,
                borderColor: useColors().borderPrimary,
                backgroundColor: useColors().background,
                paddingHorizontal: 16,
                paddingVertical: 16,
              }}
            >
              <Text style={{ fontSize: 14, color: useColors().textAssist }}>
                {currentStrings().bitcoinDominance}
              </Text>
              <Text
                style={{
                  marginTop: 8,
                  fontSize: 22,
                  fontWeight: "500",
                  color: useColors().textPrimary,
                }}
              >
                {indicator().btcDominanceText ?? `${btcPct().toFixed(2)}%`}
              </Text>

              {/* Multi-color progress bar */}
              <View
                style={{
                  marginTop: 12,
                  height: 8,
                  borderRadius: 4,
                  flexDirection: "row",
                  overflow: "hidden",
                  gap: 2,
                }}
              >
                <View
                  style={{
                    flex: Math.max(0.01, btcPct()),
                    backgroundColor: useColors().walletYellow,
                    borderRadius: 4,
                  }}
                />
                <View
                  style={{
                    flex: Math.max(0.01, otherPct()),
                    backgroundColor: useColors().borderPrimary,
                    borderRadius: 4,
                  }}
                />
              </View>

              {/* Legend */}
              <View style={{ marginTop: 10, flexDirection: "row" }}>
                <View style={{ flex: 1, flexDirection: "row", alignItems: "center", gap: 5 }}>
                  <View
                    style={{
                      width: 3,
                      height: 9,
                      borderRadius: 2,
                      backgroundColor: useColors().walletYellow,
                    }}
                  />
                  <Text style={{ fontSize: 12, color: useColors().textAssist }}>
                    {`BTC ${indicator().btcDominanceText ?? `${btcPct().toFixed(2)}%`}`}
                  </Text>
                </View>
                <View style={{ flex: 1, flexDirection: "row", alignItems: "center", gap: 5 }}>
                  <View
                    style={{
                      width: 3,
                      height: 9,
                      borderRadius: 2,
                      backgroundColor: useColors().borderPrimary,
                    }}
                  />
                  <Text style={{ fontSize: 12, color: useColors().textAssist }}>
                    {`${currentStrings().other} ${indicator().otherDominanceText ?? `${otherPct().toFixed(2)}%`}`}
                  </Text>
                </View>
              </View>
            </View>
          </View>
        );
      }}
    </If>
  );
}
