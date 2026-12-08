import { cleanup, effect, host, Scroll, signal, Text, View, windowSize, type ScrollRef } from "nsh";
import { clickBanner, clickBannerAction, closeBanner, currentBanners } from "../store";
import { useColors } from "../theme";
import type { MarketBanner } from "../types";
import { BannerCloseIcon } from "./Icons";
import { AppImage } from "./NativeImage";

const useNativeImage = Boolean(((host.params ?? {}) as Record<string, unknown>).nativeImage);

const AUTO_SWITCH_MS = 3000;
const HORIZONTAL_PADDING = 10;
const CARD_GAP = 8;

function BannerCard(props: { banner: MarketBanner; cardWidth?: number }) {
  const loadedIconUrl = signal<string | null>(null);
  effect(() => {
    if (useNativeImage) return;
    const url = props.banner.iconUrl ?? null;
    if (loadedIconUrl() !== url) {
      loadedIconUrl.set(null);
    }
  });

  const hasAction = () => Boolean(props.banner.action);
  const showDescription = () => !hasAction() && Boolean(props.banner.subtitle);
  const titleOnly = () => !showDescription();
  const iconBg = () =>
    useNativeImage || (props.banner.iconUrl && loadedIconUrl() === props.banner.iconUrl)
      ? "transparent"
      : useColors().avatarPlaceholder;

  return (
    <View
      role="button"
      onPress={() => {
        if (props.banner.actionUrl) {
          clickBanner(props.banner);
        }
      }}
      activeStyle={{ opacity: props.banner.actionUrl ? 0.92 : 1 }}
      style={{
        width: props.cardWidth ?? "100%",
        borderRadius: 8,
        borderWidth: 1,
        borderColor: useColors().borderPrimary,
        backgroundColor: useColors().background,
        paddingLeft: 16,
        paddingRight: 16,
        paddingTop: 16,
        paddingBottom: 16,
        flexDirection: "row",
        alignItems: "flex-start",
      }}
    >
      {/* Left 42x42 icon matching native DynamicBannerCard */}
      <View
        style={{
          width: 42,
          height: 42,
          borderRadius: 21,
          backgroundColor: iconBg(),
          overflow: "hidden",
          marginRight: 14,
        }}
      >
        <If when={props.banner.iconUrl}>
          {(url) => (
            <AppImage
              src={url()}
              placeholder="avatar"
              circular
              objectFit="cover"
              onLoad={() => loadedIconUrl.set(url())}
              style={{
                width: 42,
                height: 42,
                borderRadius: 21,
              }}
            />
          )}
        </If>
      </View>

      {/* Content */}
      <View style={{ flex: 1, paddingRight: 18 }}>
        <If when={props.banner.title}>
          <Text
            style={{
              fontSize: titleOnly() ? 14 : 16,
              fontWeight: titleOnly() ? "400" : "500",
              lineHeight: 20,
              color: useColors().textMinor,
              numberOfLines: 2,
            }}
          >
            {props.banner.title}
          </Text>
        </If>
        <If when={showDescription()}>
          <Text
            style={{
              marginTop: 4,
              fontSize: 14,
              lineHeight: 20,
              fontWeight: "400",
              color: useColors().textAssist,
              numberOfLines: 2,
            }}
          >
            {props.banner.subtitle}
          </Text>
        </If>
        <If when={props.banner.action}>
          {(action) => (
            <View style={{ flexDirection: "row", marginTop: 8 }}>
              <View
                role="button"
                onPress={() => clickBannerAction(props.banner, action())}
                activeStyle={{ opacity: 0.75 }}
                style={{
                  paddingHorizontal: 12,
                  paddingVertical: 3,
                  borderRadius: 24,
                  backgroundColor: useColors().backgroundWindow,
                }}
              >
                <Text
                  style={{
                    fontSize: 14,
                    lineHeight: 18,
                    fontWeight: "500",
                    color: useColors().accent,
                    numberOfLines: 1,
                  }}
                >
                  {action().label}
                </Text>
              </View>
            </View>
          )}
        </If>
      </View>

      {/* Top-right close icon matching native ic_wallet_close */}
      <If when={props.banner.canClose !== false}>
        <View
          role="button"
          onPress={() => closeBanner(props.banner)}
          activeStyle={{ opacity: 0.55 }}
          style={{
            position: "absolute",
            top: 4,
            right: 4,
            width: 36,
            height: 36,
            alignItems: "center",
            justifyContent: "center",
          }}
        >
          <BannerCloseIcon size={12} />
        </View>
      </If>
    </View>
  );
}

export function BannerSection() {
  let pagerRef: ScrollRef | null = null;
  let currentPage = 0;
  let userDragging = false;

  const cardWidth = () => Math.max(240, windowSize().width - HORIZONTAL_PADDING * 2);
  const stepWidth = () => cardWidth() + CARD_GAP;

  effect(() => {
    const count = currentBanners().length;
    currentPage = 0;
    if (count <= 1) return;
    const timer = setInterval(() => {
      if (userDragging || !pagerRef) return;
      const total = currentBanners().length;
      if (total <= 1) return;
      currentPage = (currentPage + 1) % total;
      pagerRef.scrollTo({ x: currentPage * stepWidth(), y: 0, animated: true });
    }, AUTO_SWITCH_MS);
    cleanup(() => clearInterval(timer));
  });

  return (
    <If when={currentBanners().length > 0}>
      <View style={{ paddingTop: 10 }}>
        <If
          when={currentBanners().length === 1}
          else={
            <Scroll
              ref={(node) => {
                pagerRef = node;
              }}
              horizontal
              scrollbar={false}
              snapToInterval={stepWidth()}
              disableIntervalMomentum
              onScrollDragStart={() => {
                userDragging = true;
              }}
              onScrollDragEnd={() => {
                userDragging = false;
              }}
              onScroll={(e) => {
                const step = stepWidth();
                if (step > 0) {
                  currentPage = Math.max(
                    0,
                    Math.min(currentBanners().length - 1, Math.round(e.x / step)),
                  );
                }
              }}
              style={{ width: "100%" }}
            >
              <View
                style={{
                  flexDirection: "row",
                  paddingHorizontal: HORIZONTAL_PADDING,
                  gap: CARD_GAP,
                }}
              >
                <Each of={currentBanners()} key={(b) => b.id}>
                  {(banner) => <BannerCard banner={banner()} cardWidth={cardWidth()} />}
                </Each>
              </View>
            </Scroll>
          }
        >
          <View style={{ paddingHorizontal: HORIZONTAL_PADDING }}>
            <BannerCard banner={currentBanners()[0]} />
          </View>
        </If>
      </View>
    </If>
  );
}
