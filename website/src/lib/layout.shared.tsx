import type { BaseLayoutProps } from 'fumadocs-ui/layouts/shared';
import { appName, gitConfig } from './shared';

export function baseOptions(): BaseLayoutProps {
  return {
    nav: {
      title: (
        <>
          {/* Pixel-art logo: keep it sharp when scaled. */}
          {/* eslint-disable-next-line @next/next/no-img-element -- static export, no image optimisation */}
          <img src="/logo.png" alt="" width={24} height={24} style={{ imageRendering: 'pixelated' }} />
          {appName}
        </>
      ),
    },
    githubUrl: `https://github.com/${gitConfig.user}/${gitConfig.repo}`,
  };
}
