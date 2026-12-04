export interface MenuAnchorRect {
    x: number;
    y: number;
    width: number;
    height: number;
}

/** Android measureInWindow excludes the system-bar inset while the route overlay spans it. */
export function menuAnchorWithTopInset(anchor: MenuAnchorRect, topInset: number): MenuAnchorRect {
    return {
        ...anchor,
        y: anchor.y + topInset,
    };
}

/** Use unconstrained content height; a clipped viewport cannot decide fit. */
export function resolveMenuPlacement(anchor: MenuAnchorRect, contentHeight: number, windowHeight: number): 'below' | 'above' | 'middle' {
    const margin = 8;
    if (windowHeight - anchor.y - anchor.height - margin * 2 >= contentHeight) return 'below';
    if (anchor.y - margin * 2 >= contentHeight) return 'above';
    return 'middle';
}

export function computeMenuPosition({
    anchor,
    placement,
    popupHeight,
    popupWidth,
    windowW,
    windowH,
}: {
    anchor: MenuAnchorRect;
    placement: 'below' | 'above' | 'middle';
    popupHeight: number;
    popupWidth: number;
    windowW: number;
    windowH: number;
}) {
    const margin = 8;
    const anchorRight = anchor.x + anchor.width;
    const left = Math.min(
        Math.max(anchorRight - popupWidth, margin),
        Math.max(windowW - popupWidth - margin, margin),
    );
    let top = 0;
    let maxHeight = 0;
    if (placement === 'below') {
        top = anchor.y + anchor.height + margin;
        maxHeight = Math.max(windowH - anchor.y - anchor.height - margin * 2, 0);
    } else if (placement === 'above') {
        top = anchor.y - popupHeight - margin;
        maxHeight = Math.max(anchor.y - margin * 2, 0);
    } else {
        top = Math.min(Math.max(anchor.y + anchor.height / 2 - popupHeight / 2, margin), Math.max(windowH - popupHeight - margin, margin));
        maxHeight = Math.max(windowH - margin * 2, 0);
    }
    return { top, left, maxHeight };
}
