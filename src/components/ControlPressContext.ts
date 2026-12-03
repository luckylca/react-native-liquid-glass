import { createContext, useContext } from 'react';
import type { SharedValue } from 'react-native-reanimated';

/** A trailing control can own a gesture while the row still owns the action. */
export interface ControlPressOwner {
    pressed: SharedValue<number>;
    suppressPress: SharedValue<boolean>;
    onPress?: () => void;
}
export const ControlPressContext = createContext<ControlPressOwner | null>(null);
export function useControlPress() { return useContext(ControlPressContext); }
