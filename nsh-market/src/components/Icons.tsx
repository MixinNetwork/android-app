import { Canvas, effect, host, signal, Text, View } from "nsh";
import { useColors } from "../theme";
import type { MarketSortDirection } from "../types";
import { AppImage } from "./NativeImage";

export function StarIcon(props: { filled: boolean; size?: number; color?: string }) {
  return (
    <Canvas
      style={{ width: props.size ?? 18, height: props.size ?? 18 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        cx.clearRect(0, 0, w, h);
        cx.save();
        if (props.filled) {
          // Exact path from native ic_title_favorites_checked.xml (24x24 viewport)
          const sx = w / 24;
          const sy = h / 24;
          cx.scale(sx, sy);
          cx.beginPath();
          cx.moveTo(11.552, 4.278);
          cx.bezierCurveTo(11.736, 3.907, 12.264, 3.907, 12.448, 4.278);
          cx.lineTo(14.778, 8.982);
          cx.lineTo(19.987, 9.74);
          cx.bezierCurveTo(20.398, 9.8, 20.561, 10.304, 20.263, 10.593);
          cx.lineTo(16.496, 14.248);
          cx.lineTo(17.385, 19.415);
          cx.bezierCurveTo(17.455, 19.822, 17.028, 20.134, 16.661, 19.942);
          cx.lineTo(12, 17.5);
          cx.lineTo(7.339, 19.942);
          cx.bezierCurveTo(6.972, 20.134, 6.545, 19.822, 6.615, 19.415);
          cx.lineTo(7.504, 14.248);
          cx.lineTo(3.737, 10.593);
          cx.bezierCurveTo(3.439, 10.304, 3.602, 9.8, 4.013, 9.74);
          cx.lineTo(9.222, 8.982);
          cx.lineTo(11.552, 4.278);
          cx.closePath();
          const fill = props.color ?? colors.starActive;
          cx.fillStyle = fill;
          cx.strokeStyle = fill;
          cx.lineWidth = 2;
          cx.lineJoin = "round";
          cx.fill();
          cx.stroke();
        } else {
          // Exact path from native ic_title_favorites.xml (480x480 viewport, strokeWidth=37)
          const sx = w / 480;
          const sy = h / 480;
          cx.scale(sx, sy);
          cx.beginPath();
          cx.moveTo(231.53, 92.15);
          cx.bezierCurveTo(235, 85.14, 245.04, 85.14, 248.51, 92.15);
          cx.lineTo(292.73, 181.39);
          cx.lineTo(391.54, 195.77);
          cx.bezierCurveTo(399.32, 196.91, 402.43, 206.47, 396.78, 211.95);
          cx.lineTo(325.3, 281.29);
          cx.lineTo(342.18, 379.3);
          cx.bezierCurveTo(343.51, 387.04, 335.39, 392.94, 328.45, 389.3);
          cx.lineTo(240.01, 342.98);
          cx.lineTo(151.59, 389.3);
          cx.bezierCurveTo(144.63, 392.94, 136.53, 387.04, 137.86, 379.3);
          cx.lineTo(154.74, 281.29);
          cx.lineTo(83.26, 211.95);
          cx.bezierCurveTo(77.63, 206.47, 80.72, 196.91, 88.5, 195.77);
          cx.lineTo(187.31, 181.39);
          cx.lineTo(231.53, 92.15);
          cx.closePath();
          cx.strokeStyle = props.color ?? colors.textAssist;
          cx.lineWidth = 37;
          cx.lineJoin = "round";
          cx.lineCap = "round";
          cx.stroke();
        }
        cx.restore();
      }}
    />
  );
}

export function ConfigIcon(props: { size?: number }) {
  return (
    <Canvas
      style={{ width: props.size ?? 16, height: props.size ?? 16 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        cx.clearRect(0, 0, w, h);
        // Exact paths from native ic_config.xml (16x16 viewport, 3 lines + 3 vertical ticks)
        cx.save();
        cx.scale(w / 16, h / 16);
        cx.strokeStyle = colors.textAssist;
        cx.lineWidth = 1.5;
        cx.lineCap = "round";
        cx.lineJoin = "round";

        cx.beginPath();
        cx.moveTo(2.5, 4);
        cx.lineTo(13.5, 4);
        cx.moveTo(2.5, 8);
        cx.lineTo(13.5, 8);
        cx.moveTo(2.5, 12);
        cx.lineTo(13.5, 12);
        cx.moveTo(10, 3);
        cx.lineTo(10, 5);
        cx.moveTo(5, 7);
        cx.lineTo(5, 9);
        cx.moveTo(10, 11);
        cx.lineTo(10, 13);
        cx.stroke();
        cx.restore();
      }}
    />
  );
}

export function SortIcon(props: { direction: MarketSortDirection; active: boolean }) {
  return (
    <Canvas
      style={{ width: 16, height: 16 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        cx.clearRect(0, 0, w, h);
        // Exact rounded triangles from native ic_perps_sort_*.xml (16x16 viewport)
        cx.save();
        cx.scale(w / 16, h / 16);

        const upActive = props.active && props.direction === "ASCENDING";
        const downActive = props.active && props.direction === "DESCENDING";

        // Up rounded triangle
        cx.beginPath();
        cx.moveTo(5.777, 7);
        cx.bezierCurveTo(5.12, 7, 4.76, 6.273, 5.181, 5.794);
        cx.lineTo(7.404, 3.265);
        cx.bezierCurveTo(7.714, 2.912, 8.286, 2.912, 8.596, 3.265);
        cx.lineTo(10.819, 5.794);
        cx.bezierCurveTo(11.24, 6.273, 10.88, 7, 10.223, 7);
        cx.closePath();
        cx.fillStyle = upActive ? colors.accent : colors.badgerMute;
        cx.fill();

        // Down rounded triangle
        cx.beginPath();
        cx.moveTo(5.777, 9);
        cx.bezierCurveTo(5.12, 9, 4.76, 9.727, 5.181, 10.207);
        cx.lineTo(7.404, 12.735);
        cx.bezierCurveTo(7.714, 13.088, 8.286, 13.088, 8.596, 12.735);
        cx.lineTo(10.819, 10.207);
        cx.bezierCurveTo(11.24, 9.727, 10.88, 9, 10.223, 9);
        cx.closePath();
        cx.fillStyle = downActive ? colors.accent : colors.badgerMute;
        cx.fill();

        cx.restore();
      }}
    />
  );
}

export function CloseCircleIcon(props: { size?: number }) {
  return (
    <Canvas
      style={{ width: props.size ?? 24, height: props.size ?? 24 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        const r = Math.min(w, h) / 2;
        cx.clearRect(0, 0, w, h);

        cx.beginPath();
        cx.arc(w / 2, h / 2, r - 1, 0, Math.PI * 2);
        cx.fillStyle = colors.backgroundGray;
        cx.fill();

        const d = r * 0.36;
        cx.beginPath();
        cx.moveTo(w / 2 - d, h / 2 - d);
        cx.lineTo(w / 2 + d, h / 2 + d);
        cx.moveTo(w / 2 + d, h / 2 - d);
        cx.lineTo(w / 2 - d, h / 2 + d);
        cx.strokeStyle = colors.textAssist;
        cx.lineWidth = 1.8;
        cx.lineCap = "round";
        cx.stroke();
      }}
    />
  );
}

export function CheckCircleIcon(props: { checked: boolean; size?: number }) {
  return (
    <Canvas
      style={{ width: props.size ?? 24, height: props.size ?? 24 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        const cx0 = w / 2;
        const cy0 = h / 2;
        // Native ic_asset_add_checked.webp fills ~16dp circle inside its 30dp box
        const r = Math.min(w, h) * 0.28;
        cx.clearRect(0, 0, w, h);

        if (props.checked) {
          cx.beginPath();
          cx.arc(cx0, cy0, r, 0, Math.PI * 2);
          cx.fillStyle = colors.accent;
          cx.fill();

          cx.beginPath();
          cx.moveTo(cx0 - r * 0.42, cy0 + r * 0.04);
          cx.lineTo(cx0 - r * 0.1, cy0 + r * 0.36);
          cx.lineTo(cx0 + r * 0.46, cy0 - r * 0.28);
          cx.strokeStyle = "#FFFFFF";
          cx.lineWidth = 1.8;
          cx.lineCap = "round";
          cx.lineJoin = "round";
          cx.stroke();
        } else {
          cx.beginPath();
          cx.arc(cx0, cy0, r - 0.75, 0, Math.PI * 2);
          cx.strokeStyle = colors.badgerMute;
          cx.lineWidth = 1.5;
          cx.stroke();
        }
      }}
    />
  );
}

export function ChevronRightIcon(props: { size?: number }) {
  return (
    <Canvas
      style={{ width: props.size ?? 16, height: props.size ?? 16 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        cx.clearRect(0, 0, w, h);
        cx.beginPath();
        cx.moveTo(w * 0.38, h * 0.24);
        cx.lineTo(w * 0.64, h * 0.5);
        cx.lineTo(w * 0.38, h * 0.76);
        cx.strokeStyle = colors.textAssist;
        cx.lineWidth = 1.6;
        cx.lineCap = "round";
        cx.lineJoin = "round";
        cx.stroke();
      }}
    />
  );
}

export function CheckMarkIcon(props: { size?: number }) {
  return (
    <Canvas
      style={{ width: props.size ?? 18, height: props.size ?? 18 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        cx.clearRect(0, 0, w, h);
        cx.beginPath();
        cx.moveTo(w * 0.22, h * 0.52);
        cx.lineTo(w * 0.42, h * 0.72);
        cx.lineTo(w * 0.78, h * 0.3);
        cx.strokeStyle = colors.accent;
        cx.lineWidth = 2;
        cx.lineCap = "round";
        cx.lineJoin = "round";
        cx.stroke();
      }}
    />
  );
}

export function QuoteColorIcon(props: { reversed: boolean }) {
  return (
    <Canvas
      style={{ width: 20, height: 18 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        cx.clearRect(0, 0, w, h);

        const upColor = props.reversed ? colors.marketRed : colors.marketGreen;
        const downColor = props.reversed ? colors.marketGreen : colors.marketRed;

        // Up bar + triangle on left
        cx.fillStyle = upColor;
        cx.beginPath();
        cx.moveTo(w * 0.3, h * 0.16);
        cx.lineTo(w * 0.46, h * 0.46);
        cx.lineTo(w * 0.14, h * 0.46);
        cx.closePath();
        cx.fill();
        cx.fillRect(w * 0.25, h * 0.44, w * 0.1, h * 0.38);

        // Down bar + triangle on right
        cx.fillStyle = downColor;
        cx.fillRect(w * 0.65, h * 0.18, w * 0.1, h * 0.38);
        cx.beginPath();
        cx.moveTo(w * 0.7, h * 0.84);
        cx.lineTo(w * 0.86, h * 0.54);
        cx.lineTo(w * 0.54, h * 0.54);
        cx.closePath();
        cx.fill();
      }}
    />
  );
}

export function Sparkline(props: { points?: number[]; color: string; width?: number; height?: number }) {
  return (
    <Canvas
      style={{ width: props.width ?? 60, height: props.height ?? 20 }}
      draw={(cx, size) => {
        const pts = props.points;
        const w = size.width;
        const h = size.height;
        cx.clearRect(0, 0, w, h);
        if (!pts || pts.length < 2) return;

        let min = pts[0];
        let max = pts[0];
        for (let i = 1; i < pts.length; i++) {
          if (pts[i] < min) min = pts[i];
          if (pts[i] > max) max = pts[i];
        }
        const span = max - min || 1;
        const padY = 2.5;
        const innerH = Math.max(1, h - padY * 2);
        const stepX = w / (pts.length - 1);

        cx.beginPath();
        for (let i = 0; i < pts.length; i++) {
          const x = i * stepX;
          const y = padY + (1 - (pts[i] - min) / span) * innerH;
          if (i === 0) cx.moveTo(x, y);
          else cx.lineTo(x, y);
        }
        cx.strokeStyle = props.color;
        cx.lineWidth = 1.6;
        cx.lineCap = "round";
        cx.lineJoin = "round";
        cx.stroke();
      }}
    />
  );
}

export function BannerCloseIcon(props: { size?: number }) {
  return (
    <Canvas
      style={{ width: props.size ?? 12, height: props.size ?? 12 }}
      draw={(cx, size) => {
        const colors = useColors();
        const w = size.width;
        const h = size.height;
        const pad = Math.min(w, h) * 0.16;
        cx.clearRect(0, 0, w, h);
        cx.beginPath();
        cx.moveTo(pad, pad);
        cx.lineTo(w - pad, h - pad);
        cx.moveTo(w - pad, pad);
        cx.lineTo(pad, h - pad);
        cx.strokeStyle = colors.textAssist;
        cx.lineWidth = 1.6;
        cx.lineCap = "round";
        cx.stroke();
      }}
    />
  );
}

const useNativeImage = Boolean(((host.params ?? {}) as Record<string, unknown>).nativeImage);

export function TokenAvatar(props: { symbol: string; iconUrl?: string; color?: string; size?: number }) {
  const loadedUrl = signal<string | null>(null);
  effect(() => {
    if (useNativeImage) return;
    const url = props.iconUrl ?? null;
    if (loadedUrl() !== url) {
      loadedUrl.set(null);
    }
  });

  const isLoaded = () => useNativeImage || Boolean(props.iconUrl && loadedUrl() === props.iconUrl);
  const bgColor = () => {
    if (props.iconUrl) {
      return isLoaded() ? "transparent" : useColors().avatarPlaceholder;
    }
    return props.color ?? useColors().avatarPlaceholder;
  };
  const fallbackTextColor = () => (props.color ? "#FFFFFF" : useColors().textAssist);

  return (
    <View
      style={{
        width: props.size ?? 38,
        height: props.size ?? 38,
        borderRadius: (props.size ?? 38) / 2,
        backgroundColor: bgColor(),
        alignItems: "center",
        justifyContent: "center",
        overflow: "hidden",
      }}
    >
      <If
        when={props.iconUrl}
        else={
          <Text
            style={{
              color: fallbackTextColor(),
              fontSize: (props.size ?? 38) <= 26 ? 10 : 13,
              fontWeight: "600",
            }}
          >
            {props.symbol.slice(0, 3).toUpperCase()}
          </Text>
        }
      >
        {(url) => (
          <AppImage
            src={url()}
            placeholder="avatar"
            circular
            objectFit="cover"
            onLoad={() => loadedUrl.set(url())}
            style={{
              width: props.size ?? 38,
              height: props.size ?? 38,
              borderRadius: (props.size ?? 38) / 2,
            }}
          />
        )}
      </If>
    </View>
  );
}
