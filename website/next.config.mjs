import { createMDX } from 'fumadocs-mdx/next';

const withMDX = createMDX();

/** @type {import('next').NextConfig} */
const config = {
  output: 'export',
  // The static export cannot optimize images at runtime.
  images: { unoptimized: true },
  reactStrictMode: true,
};

export default withMDX(config);
