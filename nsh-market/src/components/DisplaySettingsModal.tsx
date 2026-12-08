import { Overlay, signal, Text, View } from "nsh";
import {
  applyDisplaySettings,
  currentDisplaySettings,
  currentStrings,
  isDisplaySettingsOpen,
  setDisplaySettingsOpen,
  showsOnlyPerpetualMarkets,
} from "../store";
import { useColors } from "../theme";
import { periodLongLabel, periodShortLabel, type MarketPriceChangePeriod } from "../types";
import { CheckMarkIcon, ChevronRightIcon, CloseCircleIcon, QuoteColorIcon } from "./Icons";

export function DisplaySettingsModal() {
  const expandedRow = signal<"quote" | "period" | null>(null);

  const close = () => {
    expandedRow.set(null);
    setDisplaySettingsOpen(false);
  };

  const selectQuoteColor = (reversed: boolean) => {
    const current = currentDisplaySettings();
    applyDisplaySettings({ ...current, quoteColorReversed: reversed });
    expandedRow.set(null);
  };

  const selectPeriod = (period: MarketPriceChangePeriod) => {
    const current = currentDisplaySettings();
    applyDisplaySettings({ ...current, priceChangePeriod: period });
    expandedRow.set(null);
  };

  return (
    <If when={isDisplaySettingsOpen()}>
      <Overlay
        style={{
          position: "absolute",
          top: 0,
          right: 0,
          bottom: 0,
          left: 0,
          backgroundColor: useColors().scrim,
          justifyContent: "flex-end",
        }}
      >
        <View
          role="button"
          onPress={close}
          style={{ flex: 1, width: "100%" }}
        />
        <View
          style={{
            width: "100%",
            backgroundColor: useColors().backgroundWindow,
            borderTopLeftRadius: 16,
            borderTopRightRadius: 16,
            paddingHorizontal: 20,
            paddingTop: 12,
            paddingBottom: "calc(env(safe-area-inset-bottom) + 96px)",
          }}
        >
          {/* Sheet Header */}
          <View
            style={{
              flexDirection: "row",
              alignItems: "center",
              paddingBottom: 14,
            }}
          >
            <Text
              style={{
                flex: 1,
                fontSize: 18,
                fontWeight: "600",
                color: useColors().textPrimary,
              }}
            >
              {currentStrings().marketDisplay}
            </Text>
            <View
              role="button"
              onPress={close}
              activeStyle={{ opacity: 0.65 }}
              style={{ padding: 6 }}
            >
              <CloseCircleIcon size={26} />
            </View>
          </View>

          {/* Quote Color Row */}
          <View
            style={{
              borderRadius: 8,
              backgroundColor: useColors().background,
              overflow: "hidden",
            }}
          >
            <View
              role="button"
              onPress={() => expandedRow.set(expandedRow() === "quote" ? null : "quote")}
              activeStyle={{ opacity: 0.8 }}
              style={{
                height: 56,
                paddingHorizontal: 16,
                flexDirection: "row",
                alignItems: "center",
              }}
            >
              <Text style={{ flex: 1, fontSize: 14, color: useColors().textPrimary }}>
                {currentStrings().quoteColor}
              </Text>
              <View style={{ flexDirection: "row", alignItems: "center", gap: 4 }}>
                <Text style={{ fontSize: 14, color: useColors().textAssist }}>
                  {currentDisplaySettings().quoteColorReversed
                    ? currentStrings().redUpGreenDown
                    : currentStrings().greenUpRedDown}
                </Text>
                <ChevronRightIcon size={16} />
              </View>
            </View>

            <If when={expandedRow() === "quote"}>
              <View
                style={{
                  borderTopWidth: 1,
                  borderTopColor: useColors().borderPrimary,
                  paddingHorizontal: 16,
                }}
              >
                <View
                  role="button"
                  onPress={() => selectQuoteColor(false)}
                  activeStyle={{ opacity: 0.7 }}
                  style={{
                    height: 46,
                    flexDirection: "row",
                    alignItems: "center",
                    gap: 8,
                  }}
                >
                  <View style={{ width: 20, alignItems: "center" }}>
                    <If when={!currentDisplaySettings().quoteColorReversed}>
                      <CheckMarkIcon size={18} />
                    </If>
                  </View>
                  <Text style={{ flex: 1, fontSize: 14, color: useColors().textPrimary }}>
                    {currentStrings().greenUpRedDown}
                  </Text>
                  <QuoteColorIcon reversed={false} />
                </View>

                <View
                  style={{
                    height: 1,
                    backgroundColor: useColors().borderPrimary,
                  }}
                />

                <View
                  role="button"
                  onPress={() => selectQuoteColor(true)}
                  activeStyle={{ opacity: 0.7 }}
                  style={{
                    height: 46,
                    flexDirection: "row",
                    alignItems: "center",
                    gap: 8,
                  }}
                >
                  <View style={{ width: 20, alignItems: "center" }}>
                    <If when={currentDisplaySettings().quoteColorReversed}>
                      <CheckMarkIcon size={18} />
                    </If>
                  </View>
                  <Text style={{ flex: 1, fontSize: 14, color: useColors().textPrimary }}>
                    {currentStrings().redUpGreenDown}
                  </Text>
                  <QuoteColorIcon reversed={true} />
                </View>
              </View>
            </If>
          </View>

          {/* Price Change Row (hidden on Perps-only tabs) */}
          <If when={!showsOnlyPerpetualMarkets()}>
            <View
              style={{
                marginTop: 8,
                borderRadius: 8,
                backgroundColor: useColors().background,
                overflow: "hidden",
              }}
            >
              <View
                role="button"
                onPress={() => expandedRow.set(expandedRow() === "period" ? null : "period")}
                activeStyle={{ opacity: 0.8 }}
                style={{
                  height: 56,
                  paddingHorizontal: 16,
                  flexDirection: "row",
                  alignItems: "center",
                }}
              >
                <Text style={{ flex: 1, fontSize: 14, color: useColors().textPrimary }}>
                  {currentStrings().priceChange}
                </Text>
                <View style={{ flexDirection: "row", alignItems: "center", gap: 4 }}>
                  <Text style={{ fontSize: 14, color: useColors().textAssist }}>
                    {periodShortLabel(currentDisplaySettings().priceChangePeriod, currentStrings())}
                  </Text>
                  <ChevronRightIcon size={16} />
                </View>
              </View>

              <If when={expandedRow() === "period"}>
                <View
                  style={{
                    borderTopWidth: 1,
                    borderTopColor: useColors().borderPrimary,
                    paddingHorizontal: 16,
                  }}
                >
                  <View
                    role="button"
                    onPress={() => selectPeriod("TWENTY_FOUR_HOURS")}
                    activeStyle={{ opacity: 0.7 }}
                    style={{
                      height: 46,
                      flexDirection: "row",
                      alignItems: "center",
                      gap: 8,
                    }}
                  >
                    <View style={{ width: 20, alignItems: "center" }}>
                      <If when={currentDisplaySettings().priceChangePeriod === "TWENTY_FOUR_HOURS"}>
                        <CheckMarkIcon size={18} />
                      </If>
                    </View>
                    <Text style={{ flex: 1, fontSize: 14, color: useColors().textPrimary }}>
                      {periodLongLabel("TWENTY_FOUR_HOURS", currentStrings())}
                    </Text>
                  </View>

                  <View
                    style={{
                      height: 1,
                      backgroundColor: useColors().borderPrimary,
                    }}
                  />

                  <View
                    role="button"
                    onPress={() => selectPeriod("SEVEN_DAYS")}
                    activeStyle={{ opacity: 0.7 }}
                    style={{
                      height: 46,
                      flexDirection: "row",
                      alignItems: "center",
                      gap: 8,
                    }}
                  >
                    <View style={{ width: 20, alignItems: "center" }}>
                      <If when={currentDisplaySettings().priceChangePeriod === "SEVEN_DAYS"}>
                        <CheckMarkIcon size={18} />
                      </If>
                    </View>
                    <Text style={{ flex: 1, fontSize: 14, color: useColors().textPrimary }}>
                      {periodLongLabel("SEVEN_DAYS", currentStrings())}
                    </Text>
                  </View>
                </View>
              </If>
            </View>
          </If>
        </View>
      </Overlay>
    </If>
  );
}
