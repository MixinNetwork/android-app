import { colorScheme, setColorScheme, signal } from "nsh";

export interface MixinColors {
  background: string;
  backgroundWindow: string;
  backgroundGray: string;
  backgroundGrayLight: string;
  avatarPlaceholder: string;
  accent: string;
  accentTint: string;
  textPrimary: string;
  textMinor: string;
  textAssist: string;
  textRemarks: string;
  badgerMute: string;
  borderPrimary: string;
  borderColor: string;
  marketBadgeBackground: string;
  marketGreen: string;
  marketRed: string;
  walletYellow: string;
  warning: string;
  starActive: string;
  scrim: string;
  cardShadow: string;
}

const LIGHT_COLORS: MixinColors = {
  background: "#FFFFFF",
  backgroundWindow: "#F6F7FA",
  backgroundGray: "#E5E5E5",
  backgroundGrayLight: "#F5F7FA",
  avatarPlaceholder: "#EFEFEF",
  accent: "#3D75E3",
  accentTint: "rgba(61, 117, 227, 0.10)",
  textPrimary: "#000000",
  textMinor: "#333333",
  textAssist: "#888888",
  textRemarks: "#B3B3B3",
  badgerMute: "#B8BDC7",
  borderPrimary: "#E5E8EE",
  borderColor: "#E5E8EE",
  marketBadgeBackground: "#F6F7FA",
  marketGreen: "#00B86B",
  marketRed: "#F55666",
  walletYellow: "#FFC107",
  warning: "#F6A417",
  starActive: "#4B7CDD",
  scrim: "rgba(0, 0, 0, 0.45)",
  cardShadow: "rgba(0, 0, 0, 0.06)",
};

const DARK_COLORS: MixinColors = {
  background: "#2C3136",
  backgroundWindow: "#23272B",
  backgroundGray: "#3B3F44",
  backgroundGrayLight: "#3B3F44",
  avatarPlaceholder: "#3B3F44",
  accent: "#3D75E3",
  accentTint: "rgba(61, 117, 227, 0.18)",
  textPrimary: "#FFFFFF",
  textMinor: "#D3D4D5",
  textAssist: "#7F878F",
  textRemarks: "#6E7073",
  badgerMute: "#808691",
  borderPrimary: "rgba(255, 255, 255, 0.20)",
  borderColor: "#6E7073",
  marketBadgeBackground: "rgba(255, 255, 255, 0.12)",
  marketGreen: "#00B86B",
  marketRed: "#F55666",
  walletYellow: "#FFEE58",
  warning: "#F6A417",
  starActive: "#4B7CDD",
  scrim: "rgba(0, 0, 0, 0.62)",
  cardShadow: "rgba(0, 0, 0, 0.24)",
};

const hostForcedScheme = signal<"light" | "dark" | null>(null);

export function applyHostTheme(scheme: "light" | "dark" | "system" | undefined) {
  if (scheme === "light" || scheme === "dark") {
    hostForcedScheme.set(scheme);
    setColorScheme(scheme);
  } else if (scheme === "system") {
    hostForcedScheme.set(null);
    setColorScheme("system");
  }
}

export function isDarkTheme(): boolean {
  const forced = hostForcedScheme();
  if (forced !== null) {
    return forced === "dark";
  }
  return colorScheme() === "dark";
}

export function useColors(): MixinColors {
  return isDarkTheme() ? DARK_COLORS : LIGHT_COLORS;
}

export function quoteColor(change: number | null | undefined, reversed: boolean, colors: MixinColors): string {
  if (change === null || change === undefined || Number.isNaN(change)) {
    return colors.textAssist;
  }
  const rising = change >= 0;
  if (rising) {
    return reversed ? colors.marketRed : colors.marketGreen;
  }
  return reversed ? colors.marketGreen : colors.marketRed;
}
