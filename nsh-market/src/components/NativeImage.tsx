import { host, Image, nativeComponent, type Style } from "nsh";

interface MixinImageNativeProps {
  src?: string;
  cacheKey?: string;
  placeholder?: "avatar";
  objectFit?: "cover" | "contain" | "fill" | "none" | "scale-down";
  circular?: boolean;
  tintColor?: string;
}

const MixinImageNative = nativeComponent<MixinImageNativeProps>("MixinImage", {
  props: ["src", "cacheKey", "placeholder", "objectFit", "circular", "tintColor"],
});

const useNativeImage = Boolean(((host.params ?? {}) as Record<string, unknown>).nativeImage);

export interface AppImageProps {
  src?: string;
  cacheKey?: string;
  placeholder?: "avatar";
  objectFit?: "cover" | "contain" | "fill" | "none" | "scale-down";
  circular?: boolean;
  tintColor?: string;
  onLoad?: () => void;
  style?: Style;
}

/**
 * Shared image component: delegates to host-registered `MixinImage` (Coil 3 + shared cache + SVG)
 * when available, falling back to NSH built-in `<Image>` in standalone/test environments.
 */
export function AppImage(props: AppImageProps) {
  if (useNativeImage) {
    return (
      <MixinImageNative
        src={props.src}
        cacheKey={props.cacheKey}
        placeholder={props.placeholder}
        objectFit={props.objectFit}
        circular={props.circular}
        tintColor={props.tintColor}
        style={props.style}
      />
    );
  }
  return (
    <Image
      src={props.src ?? ""}
      onLoad={props.onLoad}
      style={{
        ...props.style,
        objectFit: props.objectFit,
        tintColor: props.tintColor,
      }}
    />
  );
}
