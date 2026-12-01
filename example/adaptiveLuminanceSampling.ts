export interface ImageSampleRect {
    x: number;
    y: number;
    width: number;
    height: number;
}

/** Map a screen-space point into a center-cropped image and return a safe sample rectangle. */
export function coverImageSampleRect(
    imageWidth: number,
    imageHeight: number,
    viewportWidth: number,
    viewportHeight: number,
    pointX: number,
    pointY: number,
    requestedSize = 5,
): ImageSampleRect | null {
    if (![imageWidth, imageHeight, viewportWidth, viewportHeight, pointX, pointY].every(Number.isFinite)) return null;
    if (imageWidth <= 0 || imageHeight <= 0 || viewportWidth <= 0 || viewportHeight <= 0) return null;

    const sampleWidth = Math.min(imageWidth, Math.max(1, Math.floor(requestedSize)));
    const sampleHeight = Math.min(imageHeight, Math.max(1, Math.floor(requestedSize)));
    const scale = Math.max(viewportWidth / imageWidth, viewportHeight / imageHeight);
    const renderedWidth = imageWidth * scale;
    const renderedHeight = imageHeight * scale;
    const imageX = (pointX - (viewportWidth - renderedWidth) / 2) / scale;
    const imageY = (pointY - (viewportHeight - renderedHeight) / 2) / scale;
    const x = Math.min(imageWidth - sampleWidth, Math.max(0, Math.round(imageX - (sampleWidth - 1) / 2)));
    const y = Math.min(imageHeight - sampleHeight, Math.max(0, Math.round(imageY - (sampleHeight - 1) / 2)));
    return { x, y, width: sampleWidth, height: sampleHeight };
}

function linearizeSrgb(value: number) {
    const channel = Math.max(0, Math.min(1, value / 255));
    return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
}

/** Average relative luminance for RGBA_8888 pixels returned by Skia readPixels. */
export function averageRgbaRelativeLuminance(pixels: ArrayLike<number> | null): number | null {
    if (!pixels || pixels.length < 4) return null;
    let total = 0;
    let count = 0;
    for (let index = 0; index + 3 < pixels.length; index += 4) {
        const alpha = Math.max(0, Math.min(1, pixels[index + 3] / 255));
        if (alpha <= 0) continue;
        const red = linearizeSrgb(pixels[index]);
        const green = linearizeSrgb(pixels[index + 1]);
        const blue = linearizeSrgb(pixels[index + 2]);
        total += 0.2126 * red + 0.7152 * green + 0.0722 * blue;
        count++;
    }
    return count > 0 ? total / count : null;
}
