import { getCache } from '@vercel/functions';
import { handle } from '../lib/relay.mjs';

// The Runtime Cache is shared by every instance in this function's one region (vercel.json).
export default {
  async fetch(request) {
    const cache = getCache({ namespace: 'login' });
    return handle(request, {
      env: process.env,
      store: {
        get: (k) => cache.get(k),
        set: (k, v, ttl) => cache.set(k, v, { ttl }),
        delete: (k) => cache.delete(k),
      },
    });
  },
};
