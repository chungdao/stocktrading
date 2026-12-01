export const money = (n) =>
  n.toLocaleString("en-US", { style: "currency", currency: "USD" });

export const signedMoney = (n) => (n > 0 ? "+" : n < 0 ? "−" : "") + money(Math.abs(n));

export const signedPercent = (n) =>
  (n > 0 ? "+" : n < 0 ? "−" : "") + Math.abs(n).toFixed(2) + "%";

export const tone = (n) => (n > 0 ? "gain" : n < 0 ? "loss" : "flat");

export const time = (iso) =>
  new Date(iso).toLocaleTimeString("en-US", { hour: "numeric", minute: "2-digit", second: "2-digit" });
