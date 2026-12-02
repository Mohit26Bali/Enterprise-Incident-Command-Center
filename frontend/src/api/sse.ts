/**
 * Reads server-sent events (the live feed of incident changes, D44).
 * The browser's EventSource cannot send the login header, so the screens read the stream with fetch and split it here.
 * This file has no browser code, so it is checked on its own (npm run check:sse).
 */

export interface SseEvent {
  /** The name the server gave the event ("incident", "ready"); "message" when it gave none. */
  event: string;
  data: string;
}

/**
 * Takes what has arrived so far and returns the complete events in it, and the unfinished rest to put in front of the next piece.
 * An event ends with an empty line. A line that starts with ":" is a comment (the server's sign of life) and is ignored.
 */
export function parseSse(buffer: string): { events: SseEvent[]; rest: string } {
  const text = buffer.replace(/\r\n/g, '\n');
  const blocks = text.split('\n\n');
  const rest = blocks.pop() ?? '';
  const events: SseEvent[] = [];
  for (const block of blocks) {
    let event = 'message';
    const data: string[] = [];
    for (const line of block.split('\n')) {
      if (line === '' || line.startsWith(':')) continue;
      const colon = line.indexOf(':');
      const field = colon < 0 ? line : line.slice(0, colon);
      const value = colon < 0 ? '' : line.slice(colon + 1).replace(/^ /, '');
      if (field === 'event') event = value;
      else if (field === 'data') data.push(value);
    }
    if (data.length > 0) events.push({ event, data: data.join('\n') });
  }
  return { events, rest };
}
