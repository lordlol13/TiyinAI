import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

export default defineConfig({
  plugins: [react()],
  test: {
    environment: 'jsdom',
    include: ['src/**/*.flow.test.tsx'],
    setupFiles: ['./src/testSetup.ts'],
  },
});
