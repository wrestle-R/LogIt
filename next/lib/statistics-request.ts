export class StatisticsRequestTracker {
  #version = 0;

  begin() {
    return ++this.#version;
  }

  invalidate() {
    this.#version++;
  }

  isCurrent(requestId: number) {
    return requestId === this.#version;
  }
}

export function createCachedLoader<T>(loader: () => Promise<T>) {
  let cached: T | null = null;
  let pending: Promise<T> | null = null;

  return {
    get(): T | null {
      return cached;
    },
    load(): Promise<T> {
      if (cached !== null) return Promise.resolve(cached);
      if (!pending) {
        pending = loader().then(
          (value) => {
            cached = value;
            return value;
          },
          (error) => {
            pending = null;
            throw error;
          },
        );
      }
      return pending;
    },
  };
}
