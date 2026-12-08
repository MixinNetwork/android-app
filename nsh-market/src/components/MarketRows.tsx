import { Text, View } from "nsh";
import {
  currentDisplaySettings,
  effectivePriceChangePeriod,
  entryChangeValue,
  isEntryFavored,
  openEntry,
  showsMarketCapColumn,
  toggleFavorite,
} from "../store";
import { quoteColor, useColors } from "../theme";
import { formatPercent, type MarketListEntry } from "../types";
import { Sparkline, StarIcon, TokenAvatar } from "./Icons";
import { AppImage } from "./NativeImage";

export function MarketRow(props: { entry: MarketListEntry }) {
  const change = () => entryChangeValue(props.entry);
  const reversed = () => currentDisplaySettings().quoteColorReversed;
  const changeColor = () => quoteColor(change(), reversed(), useColors());
  const isPerps = () => props.entry.kind === "perpetual";
  const showMCap = () => showsMarketCapColumn() && !isPerps();

  const subtitleText = () => {
    if (props.entry.subtitleText) {
      return props.entry.subtitleText;
    }
    if (showMCap()) {
      return props.entry.marketCapText ?? props.entry.volumeText;
    }
    return `Vol ${props.entry.volumeText}`;
  };

  const displayChangeText = () => props.entry.changeText ?? formatPercent(change());
  const favored = () => isEntryFavored(props.entry);

  const priceFontSize = () => {
    const len = props.entry.priceText.length;
    if (len > 15) return 10.5;
    if (len > 12) return 12;
    return 14;
  };

  const changeFontSize = () => {
    const base = isPerps() ? 14 : 12;
    const len = displayChangeText().length;
    if (len > 10) return Math.max(9, base - 3);
    if (len > 8) return Math.max(10, base - 1.5);
    return base;
  };

  const sparklinePoints = () => {
    if (isPerps()) return undefined;
    return effectivePriceChangePeriod() === "SEVEN_DAYS"
      ? (props.entry.sparkline7d ?? props.entry.sparkline24h)
      : props.entry.sparkline24h;
  };

  return (
    <View
      role="button"
      onPress={() => openEntry(props.entry)}
      activeStyle={{ backgroundColor: useColors().backgroundGrayLight }}
      style={{
        flexDirection: "row",
        alignItems: "center",
        paddingLeft: 10,
        paddingRight: 16,
        paddingTop: 10,
        paddingBottom: 14,
        backgroundColor: useColors().background,
      }}
    >
      {/* Favorite star */}
      <View
        role="button"
        onPress={() => toggleFavorite(props.entry)}
        activeStyle={{ opacity: 0.6 }}
        style={{
          width: 24,
          height: 24,
          borderRadius: 12,
          alignItems: "center",
          justifyContent: "center",
          marginRight: 6,
        }}
      >
        <StarIcon filled={favored()} size={18} />
      </View>

      {/* Token icon */}
      <TokenAvatar
        symbol={props.entry.symbol}
        iconUrl={props.entry.iconUrl}
        color={props.entry.avatarColor}
        size={38}
      />

      {/* Symbol + rank/leverage + volume */}
      <View style={{ marginLeft: 10, gap: 4, flexShrink: 1 }}>
        <View style={{ flexDirection: "row", alignItems: "center", gap: 5 }}>
          <Text
            style={{
              fontSize: 14,
              lineHeight: 14,
              fontWeight: "400",
              color: useColors().textPrimary,
            }}
          >
            {props.entry.symbol}
          </Text>
          <If when={isPerps() && props.entry.leverage}>
            {(lev) => (
              <View
                style={{
                  borderRadius: 4,
                  backgroundColor: useColors().marketBadgeBackground,
                  paddingHorizontal: 2,
                  paddingVertical: 1,
                }}
              >
                <Text
                  style={{
                    fontSize: 12,
                    lineHeight: 14,
                    fontWeight: "400",
                    color: useColors().textAssist,
                  }}
                >
                  {`${lev()}x`}
                </Text>
              </View>
            )}
          </If>
        </View>

        <View style={{ flexDirection: "row", alignItems: "center", gap: 4 }}>
          <If when={showMCap()}>
            <View
              style={{
                borderRadius: 4,
                backgroundColor: useColors().marketBadgeBackground,
                paddingHorizontal: 4,
              }}
            >
              <Text
                style={{
                  fontSize: 12,
                  lineHeight: 14,
                  color: useColors().textAssist,
                }}
              >
                {props.entry.marketCapRank || "-"}
              </Text>
            </View>
          </If>
          <Text
            style={{
              fontSize: 12,
              lineHeight: 12,
              color: useColors().textAssist,
              numberOfLines: 1,
            }}
          >
            {subtitleText()}
          </Text>
        </View>
      </View>

      {/* Price */}
      <View style={{ flex: 1, alignItems: "flex-end", paddingLeft: 8, marginRight: 4 }}>
        <Text
          style={{
            fontSize: priceFontSize(),
            fontWeight: "500",
            color: useColors().textPrimary,
            textAlign: "right",
            numberOfLines: 1,
          }}
        >
          {props.entry.priceText}
        </Text>
      </View>

      {/* Sparkline + Change % */}
      <View
        style={{
          width: 66,
          minHeight: 36,
          alignItems: "flex-end",
          justifyContent: "center",
        }}
      >
        <If when={!isPerps() && (props.entry.sparklineUrl || sparklinePoints())}>
          <If
            when={props.entry.sparklineUrl}
            else={<Sparkline points={sparklinePoints()} color={changeColor()} width={60} height={20} />}
          >
            {(url) => (
              <AppImage
                src={url()}
                cacheKey={props.entry.sparklineCacheKey}
                objectFit="fill"
                tintColor={changeColor()}
                style={{ width: 60, height: 20 }}
              />
            )}
          </If>
        </If>
        <Text
          style={{
            fontSize: changeFontSize(),
            fontWeight: "400",
            color: changeColor(),
            textAlign: "right",
            numberOfLines: 1,
          }}
        >
          {displayChangeText()}
        </Text>
      </View>
    </View>
  );
}
