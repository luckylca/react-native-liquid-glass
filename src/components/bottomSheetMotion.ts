const REFERENCE_DISMISS_DISTANCE = 150;
const HANDLE_CENTER_FROM_TOP = 12;
const SHORT_SHEET_DRAG_RATIO = 0.65;

/** Keep the reference 150dp threshold unless the sheet is too short to reach it. */
export function getBottomSheetDismissThreshold(sheetHeight: number): number {
    if (!Number.isFinite(sheetHeight) || sheetHeight <= 0) return REFERENCE_DISMISS_DISTANCE;
    const availableDrag = Math.max(0, sheetHeight - HANDLE_CENTER_FROM_TOP);
    return Math.min(REFERENCE_DISMISS_DISTANCE, availableDrag * SHORT_SHEET_DRAG_RATIO);
}
