import { createContext, useContext } from 'react';
import type { SharedValue } from 'react-native-reanimated';

/** A row owns the action; its passive trailing control still shares the press. */
export const ControlPressContext = createContext<SharedValue<number> | null>(null);
export function useControlPress() { return useContext(ControlPressContext); }
