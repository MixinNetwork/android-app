import { effect, Scroll, signal, Text, View, windowSize, type ScrollRef } from "nsh";
import {
  currentSortState,
  currentStrings,
  currentSubTab,
  currentTopTab,
  effectivePriceChangePeriod,
  selectSubTab,
  selectTopTab,
  setDisplaySettingsOpen,
  showsMarketCapColumn,
  toggleSort,
} from "../store";
import { useColors } from "../theme";
import {
  periodShortLabel,
  subTabLabel,
  subTabsForTopTab,
  TOP_TABS,
  topTabLabel,
  type MarketSortColumn,
} from "../types";
import { ConfigIcon, SortIcon, StarIcon } from "./Icons";

export function TopTabs() {
  let scrollRef: ScrollRef | null = null;
  const layoutVersion = signal(0);
  let viewportWidth = 0;
  const itemBounds = new Map<string, { x: number; width: number }>();
  let lastCenteredTab: string | null = null;

  const centerTab = (tab: string, animated: boolean) => {
    const vw = viewportWidth > 0 ? viewportWidth : windowSize().width;
    if (!scrollRef || !Number.isFinite(vw) || vw <= 0) return;
    const item = itemBounds.get(tab);
    if (!item || !Number.isFinite(item.x) || !Number.isFinite(item.width)) return;
    let contentRight = 0;
    for (const b of itemBounds.values()) {
      contentRight = Math.max(contentRight, b.x + b.width);
    }
    const maxOffset = Math.max(0, contentRight + 10 - vw);
    const targetX = Math.max(0, Math.min(maxOffset, item.x + item.width / 2 - vw / 2));
    if (Number.isFinite(targetX)) {
      scrollRef.scrollTo({ x: targetX, y: 0, animated });
    }
  };

  effect(() => {
    const selected = currentTopTab();
    layoutVersion();
    const vw = viewportWidth > 0 ? viewportWidth : windowSize().width;
    if (Number.isFinite(vw) && vw > 0 && itemBounds.has(selected)) {
      const animated = lastCenteredTab !== null && lastCenteredTab !== selected;
      centerTab(selected, animated);
      lastCenteredTab = selected;
    }
  });

  return (
    <Scroll
      ref={(node) => {
        scrollRef = node;
      }}
      horizontal
      scrollbar={false}
      onLayout={(e) => {
        const w = e.bounds.size.width;
        if (Number.isFinite(w) && Math.abs(w - viewportWidth) > 0.5) {
          viewportWidth = w;
          layoutVersion.update((v) => v + 1);
        }
      }}
      style={{
        width: "100%",
        backgroundColor: useColors().background,
      }}
    >
      <View
        style={{
          flexDirection: "row",
          alignItems: "center",
          paddingHorizontal: 10,
          gap: 10,
        }}
      >
        <Each of={TOP_TABS} key={(tab) => tab}>
          {(tab) => {
            const selected = () => currentTopTab() === tab();
            return (
              <View
                role="button"
                onPress={() => selectTopTab(tab())}
                onLayout={(e) => {
                  const key = tab();
                  const x = e.bounds.origin.x;
                  const width = e.bounds.size.width;
                  if (!Number.isFinite(x) || !Number.isFinite(width)) return;
                  const prev = itemBounds.get(key);
                  if (
                    !prev ||
                    Math.abs(prev.x - x) > 0.5 ||
                    Math.abs(prev.width - width) > 0.5
                  ) {
                    itemBounds.set(key, { x, width });
                    layoutVersion.update((v) => v + 1);
                  }
                }}
                activeStyle={{ opacity: 0.75 }}
                style={{
                  height: 38,
                  paddingHorizontal: 14,
                  borderRadius: 999,
                  borderWidth: 1,
                  alignItems: "center",
                  justifyContent: "center",
                  borderColor: selected() ? useColors().accent : useColors().borderPrimary,
                  backgroundColor: selected() ? useColors().accentTint : useColors().background,
                }}
              >
                <Text
                  style={{
                    fontSize: 14,
                    fontWeight: "400",
                    color: selected() ? useColors().accent : useColors().textMinor,
                  }}
                >
                  {topTabLabel(tab(), currentStrings())}
                </Text>
              </View>
            );
          }}
        </Each>
      </View>
    </Scroll>
  );
}

export function SubTabs() {
  const tabs = () => subTabsForTopTab(currentTopTab());
  let scrollRef: ScrollRef | null = null;
  const layoutVersion = signal(0);
  let viewportWidth = 0;
  let trackedTopTab = currentTopTab();
  const itemBounds = new Map<string, { x: number; width: number }>();
  let lastCenteredKey: string | null = null;

  effect(() => {
    const topTab = currentTopTab();
    const selected = currentSubTab();
    const currentTabs = tabs();
    layoutVersion();

    const topTabChanged = topTab !== trackedTopTab;
    if (topTabChanged) {
      trackedTopTab = topTab;
      lastCenteredKey = null;
    }

    const vw = viewportWidth > 0 ? viewportWidth : windowSize().width;
    if (!scrollRef || !Number.isFinite(vw) || vw <= 0) return;

    if (!selected) {
      if (topTabChanged) {
        scrollRef.scrollTo({ x: 0, y: 0, animated: false });
      }
      return;
    }

    const item = itemBounds.get(selected);
    if (!item || !Number.isFinite(item.x) || !Number.isFinite(item.width)) {
      if (topTabChanged) {
        scrollRef.scrollTo({ x: 0, y: 0, animated: false });
      }
      return;
    }

    let contentRight = 0;
    let allMeasured = true;
    for (const t of currentTabs) {
      const b = itemBounds.get(t);
      if (b && Number.isFinite(b.x) && Number.isFinite(b.width)) {
        contentRight = Math.max(contentRight, b.x + b.width);
      } else {
        allMeasured = false;
      }
    }

    const desiredX = Math.max(0, item.x + item.width / 2 - vw / 2);
    const targetX = allMeasured
      ? Math.min(Math.max(0, contentRight + 20 - vw), desiredX)
      : desiredX;
    const key = `${topTab}:${selected}`;
    const animated = !topTabChanged && lastCenteredKey !== null && lastCenteredKey !== key;

    if (Number.isFinite(targetX)) {
      scrollRef.scrollTo({ x: targetX, y: 0, animated });
      lastCenteredKey = key;
    }
  });

  return (
    <Scroll
      ref={(node) => {
        scrollRef = node;
      }}
      horizontal
      scrollbar={false}
      onLayout={(e) => {
        const w = e.bounds.size.width;
        if (Number.isFinite(w) && Math.abs(w - viewportWidth) > 0.5) {
          viewportWidth = w;
          layoutVersion.update((v) => v + 1);
        }
      }}
      style={{
        width: "100%",
        backgroundColor: useColors().background,
      }}
    >
      <View
        style={{
          flexDirection: "row",
          alignItems: "center",
          paddingLeft: currentTopTab() === "STOCK" ? 10 : 6,
          paddingRight: 20,
          gap: 10,
        }}
      >
        <Each of={tabs()} key={(tab) => tab}>
          {(tab) => {
            const selected = () => currentSubTab() === tab();
            const handleItemLayout = (e: { bounds: { origin: { x: number }; size: { width: number } } }) => {
              const key = tab();
              const x = e.bounds.origin.x;
              const width = e.bounds.size.width;
              if (!Number.isFinite(x) || !Number.isFinite(width)) return;
              const prev = itemBounds.get(key);
              if (
                !prev ||
                Math.abs(prev.x - x) > 0.5 ||
                Math.abs(prev.width - width) > 0.5
              ) {
                itemBounds.set(key, { x, width });
                layoutVersion.update((v) => v + 1);
              }
            };
            return (
              <If
                when={tab() === "FAVORITE"}
                else={
                  <View
                    role="button"
                    onPress={() => selectSubTab(tab())}
                    onLayout={handleItemLayout}
                    activeStyle={{ opacity: 0.7 }}
                    style={{
                      height: 28,
                      paddingHorizontal: 8,
                      borderRadius: 999,
                      alignItems: "center",
                      justifyContent: "center",
                      backgroundColor: selected() ? useColors().accentTint : "transparent",
                    }}
                  >
                    <Text
                      style={{
                        fontSize: 14,
                        color: selected() ? useColors().accent : useColors().textAssist,
                      }}
                    >
                      {subTabLabel(tab(), currentStrings())}
                    </Text>
                  </View>
                }
              >
                <View
                  role="button"
                  onPress={() => selectSubTab(tab())}
                  onLayout={handleItemLayout}
                  activeStyle={{ opacity: 0.7 }}
                  style={{
                    height: 28,
                    paddingHorizontal: 7,
                    borderRadius: 999,
                    alignItems: "center",
                    justifyContent: "center",
                    backgroundColor: selected() ? useColors().accentTint : "transparent",
                  }}
                >
                  <StarIcon
                    filled={false}
                    size={18}
                    color={selected() ? useColors().accent : useColors().textAssist}
                  />
                </View>
              </If>
            );
          }}
        </Each>
      </View>
    </Scroll>
  );
}

function SortLabel(props: { text: string; column: MarketSortColumn; alignEnd?: boolean }) {
  const active = () => currentSortState().column === props.column;
  const direction = () => currentSortState().direction;
  return (
    <View
      role="button"
      onPress={() => toggleSort(props.column)}
      activeStyle={{ opacity: 0.65 }}
      style={{
        flexDirection: "row",
        alignItems: "center",
        justifyContent: props.alignEnd ? "flex-end" : "flex-start",
        paddingVertical: 4,
        gap: 4,
      }}
    >
      <Text
        style={{
          fontSize: 12,
          color: useColors().textAssist,
        }}
      >
        {props.text}
      </Text>
      <SortIcon active={active()} direction={direction()} />
    </View>
  );
}

export function MarketListHeader() {
  return (
    <View
      style={{
        flexDirection: "row",
        alignItems: "center",
        paddingLeft: 10,
        paddingRight: 16,
        backgroundColor: useColors().background,
      }}
    >
      <View
        role="button"
        onPress={() => setDisplaySettingsOpen(true)}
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
        <ConfigIcon size={16} />
      </View>

      <View style={{ flex: 1, flexDirection: "row", alignItems: "center" }}>
        <View style={{ flex: 1 }}>
          <SortLabel
            text={showsMarketCapColumn() ? currentStrings().marketCap : currentStrings().vol}
            column="VOLUME"
          />
        </View>
        <View style={{ width: 96, alignItems: "flex-end", marginRight: 4 }}>
          <SortLabel text={currentStrings().price} column="PRICE" alignEnd />
        </View>
        <View style={{ width: 66, alignItems: "flex-end", marginRight: -5 }}>
          <SortLabel
            text={periodShortLabel(effectivePriceChangePeriod(), currentStrings())}
            column="CHANGE"
            alignEnd
          />
        </View>
      </View>
    </View>
  );
}
