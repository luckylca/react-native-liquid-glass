import React, { createContext, useContext } from 'react';

export type SurfaceEnvironment = 'page' | 'glassOverlay';

const SurfaceEnvironmentContext = createContext<SurfaceEnvironment>('page');
const GroupedSurfaceContext = createContext(false);
const DialogContentContext = createContext(false);

/** Dialog actions share the card's glass and use its solid capsule interaction. */
export function GlassDialogContentScope({ children }: { children: React.ReactNode }) {
    return (
        <DialogContentContext.Provider value={true}>
            <GlassOverlayContentScope>{children}</GlassOverlayContentScope>
        </DialogContentContext.Provider>
    );
}

export function useIsInsideDialog() {
    return useContext(DialogContentContext);
}

/** Marks content whose parent is already the large Glass overlay surface. */
export function GlassOverlayContentScope({ children }: { children: React.ReactNode }) {
    return (
        <SurfaceEnvironmentContext.Provider value="glassOverlay">
            {children}
        </SurfaceEnvironmentContext.Provider>
    );
}

export function useSurfaceEnvironment() {
    return useContext(SurfaceEnvironmentContext);
}

/** Prevents double-nested glass panels when PreferenceGroup wraps SurfaceGroup. */
export function GroupedSurfaceScope({ children }: { children: React.ReactNode }) {
    return (
        <GroupedSurfaceContext.Provider value={true}>
            {children}
        </GroupedSurfaceContext.Provider>
    );
}

export function useIsInsideGroupedSurface() {
    return useContext(GroupedSurfaceContext);
}
