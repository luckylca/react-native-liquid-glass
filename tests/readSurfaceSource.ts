import { readFileSync } from 'node:fs';
import { join } from 'node:path';
export const surfaceSource = ['surface/MaterialProvider.tsx', 'surface/PortalLayers.tsx',
    'surface/InlineSurface.tsx', 'GlassSurface.tsx', 'surface/NativeSurface.tsx',
    'surface/contexts.tsx'].map(file => readFileSync(join(import.meta.dirname, '../src', file), 'utf8')).join('\n');
