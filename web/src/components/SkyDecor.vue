<script setup>
/* 背景装饰：极光、网格与低透明度四旋翼线框。纯装饰，对读屏隐藏。 */
</script>

<template>
  <div class="sky-decor" aria-hidden="true">
    <div class="aurora a1"></div>
    <div class="aurora a2"></div>
    <div class="aurora a3"></div>
    <div class="grid-floor"></div>
    <svg class="ghost-drone" viewBox="0 0 600 600">
      <g fill="none" stroke="currentColor" stroke-width="1.1">
        <circle cx="300" cy="300" r="286" stroke-dasharray="2 14" opacity=".45"/>
        <circle cx="300" cy="300" r="210" opacity=".25"/>
        <path d="M300 300 104 124M300 300l196-176M300 300 104 476M300 300l196 176"/>
        <circle cx="104" cy="124" r="84" stroke-dasharray="3 10"/>
        <circle cx="496" cy="124" r="84" stroke-dasharray="3 10"/>
        <circle cx="104" cy="476" r="84" stroke-dasharray="3 10"/>
        <circle cx="496" cy="476" r="84" stroke-dasharray="3 10"/>
        <circle cx="104" cy="124" r="56" opacity=".5"/><circle cx="496" cy="124" r="56" opacity=".5"/>
        <circle cx="104" cy="476" r="56" opacity=".5"/><circle cx="496" cy="476" r="56" opacity=".5"/>
        <rect x="238" y="254" width="124" height="92" rx="26"/>
        <rect x="258" y="272" width="84" height="42" rx="12" opacity=".6"/>
        <circle cx="300" cy="382" r="26"/><circle cx="300" cy="382" r="11"/>
        <path d="M300 300v-24M300 300h24"/>
      </g>
    </svg>
    <div class="scanline"></div>
  </div>
</template>
