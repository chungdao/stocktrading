// Talks to the Spring Boot backend. In dev, Vite proxies /api to localhost:8080.
// For a deployed build, set VITE_API_URL (e.g. https://api.example.com).
const BASE = import.meta.env.VITE_API_URL ?? "";

async function request(path, options = {}) {
  const res = await fetch(`${BASE}/api${path}`, {
    headers: { "Content-Type": "application/json" },
    ...options,
  });

  if (!res.ok) {
    let message = `Request failed (${res.status})`;
    try {
      const body = await res.json();
      if (body.message) message = body.message;
    } catch {
      /* response had no JSON body */
    }
    throw new Error(message);
  }
  return res.status === 204 ? null : res.json();
}

export const api = {
  stocks: () => request("/stocks"),
  portfolio: () => request("/portfolio"),
  orders: () => request("/orders"),
  order: (id) => request(`/orders/${id}`),
  placeOrder: (order) =>
    request("/orders", { method: "POST", body: JSON.stringify(order) }),
  reset: () => request("/reset", { method: "POST" }),
};
