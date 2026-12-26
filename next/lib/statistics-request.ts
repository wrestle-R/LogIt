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
