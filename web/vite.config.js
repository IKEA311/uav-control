import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
import { fileURLToPath, URL } from "node:url";

// 构建产物直接落到 Spring Boot 的静态目录，jar 里就是一份前端，
// 部署时不需要再单独挂一个 Nginx 去做静态托管。
export default defineConfig({
  base: "./",
  plugins: [vue()],
  resolve: {
    alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) }
  },
  build: {
    outDir: "../src/main/resources/static",
    emptyOutDir: true,
    chunkSizeWarningLimit: 1200
  },
  server: {
    // 本地起后端（8080）后，`npm run dev` 直接代理过去，省得每次都打包
    proxy: {
      "/api": "http://127.0.0.1:8080",
      "/actuator": "http://127.0.0.1:8080",
      "/ws": { target: "ws://127.0.0.1:8080", ws: true }
    }
  }
});
