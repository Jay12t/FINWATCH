import { useLayoutEffect, useState, type CSSProperties, type RefObject } from "react";

/**
 * Styles for one shared background that slides to the current item of a menu. Its place always
 * comes from the item itself, so it follows clicks, the back button and resizing alike.
 *
 * @param current changes whenever the current item or its layout may have changed
 */
export function useSlidingIndicator(
  menu: RefObject<HTMLElement | null>, itemSelector: string, current: string,
): CSSProperties | undefined {
  const [style, setStyle] = useState<CSSProperties>();

  useLayoutEffect(() => {
    function place() {
      const item = menu.current?.querySelector<HTMLElement>(itemSelector);
      setStyle(item ? {
        width: item.offsetWidth,
        height: item.offsetHeight,
        transform: `translate(${item.offsetLeft}px, ${item.offsetTop}px)`,
      } : undefined);
    }
    place();
    if (!menu.current || !window.ResizeObserver) return;
    const observer = new ResizeObserver(place);
    observer.observe(menu.current);
    return () => observer.disconnect();
  }, [menu, itemSelector, current]);

  return style;
}
