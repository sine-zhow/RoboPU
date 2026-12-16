import { defineConfig } from "vite";

// base "./"：构建产物可直接以静态文件方式从任意子路径打开
export default defineConfig({
  base: "./",
  build: {
    outDir: "dist",
    target: "es2022",
  },
});