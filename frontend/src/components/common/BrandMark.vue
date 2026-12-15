<template>
  <span class="brand">
    <span class="brand-symbol" aria-hidden="true"><i></i><i></i><i></i><i></i></span>
    <span>Campus<span class="brand-club">Club</span></span>
  </span>
</template>

<style scoped>
.brand { display: inline-flex; align-items: center; gap: 10px; color: var(--cc-ink); font-size: 21px; font-weight: 750; line-height: 1; letter-spacing: -.055em; white-space: nowrap; }
.brand-club { color: var(--cc-accent); }
.brand-symbol { display: grid; grid-template-columns: repeat(2, 7px); grid-template-rows: repeat(2, 7px); place-content: center; gap: 2px; width: 32px; height: 32px; border-radius: 8px; background: var(--cc-accent); }
.brand-symbol i { background: white; border-radius: 4px 4px 1px 4px; }
.brand-symbol i:nth-child(2) { transform: rotate(90deg); }
.brand-symbol i:nth-child(3) { transform: rotate(-90deg); }
.brand-symbol i:nth-child(4) { transform: rotate(180deg); }
</style>
