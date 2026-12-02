// Checks the reader of the live feed (src/api/sse.ts) on its own, with no browser and no backend:
//   npm run check:sse
// It runs the TypeScript file directly (Node 22 with --experimental-strip-types).
import { parseSse } from '../src/api/sse.ts';

let failed = 0;
const check = (name, ok, detail = '') => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : '  ' + detail}`); };
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);

let r = parseSse('event: incident\ndata: {"id":5,"number":"INC0010011","state":"RESOLVED"}\n\n');
check('one complete event is read, with its name and data', same(r.events, [{ event: 'incident', data: '{"id":5,"number":"INC0010011","state":"RESOLVED"}' }]) && r.rest === '', JSON.stringify(r));

r = parseSse('event: incident\ndata: {"id":5}\n\nevent: incident\ndata: {"id":6}\n\n');
check('two events in one piece are both read', r.events.length === 2 && r.events[1].data === '{"id":6}');

r = parseSse('event: incident\ndata: {"id"');
check('half an event is not read yet, it is kept as the rest', r.events.length === 0 && r.rest === 'event: incident\ndata: {"id"', JSON.stringify(r));

const first = parseSse('event: incident\ndata: {"id"');
const second = parseSse(first.rest + ':7}\n\n');
check('the rest joined to the next piece gives the whole event', second.events.length === 1 && second.events[0].data === '{"id":7}', JSON.stringify(second));

r = parseSse(': keepalive\n\n');
check('a sign of life (a comment) gives no event', r.events.length === 0 && r.rest === '', JSON.stringify(r));

r = parseSse(': keepalive\n\nevent: ready\ndata: connected\n\n');
check('a sign of life before an event does not disturb it', r.events.length === 1 && r.events[0].event === 'ready');

r = parseSse('data: no name\n\n');
check('an event without a name is called "message"', r.events[0].event === 'message' && r.events[0].data === 'no name');

r = parseSse('event: incident\r\ndata: {"id":8}\r\n\r\n');
check('lines that end with CR LF are read the same', r.events.length === 1 && r.events[0].data === '{"id":8}', JSON.stringify(r));

r = parseSse('event: x\ndata: one\ndata: two\n\n');
check('several data lines of one event are joined with a new line', r.events[0].data === 'one\ntwo');

r = parseSse('data:tight\n\n');
check('a data line without a space after the colon is read', r.events[0].data === 'tight');

console.log(failed === 0 ? '\nALL CHECKS PASSED' : `\n${failed} CHECK(S) FAILED`);
process.exit(failed === 0 ? 0 : 1);
