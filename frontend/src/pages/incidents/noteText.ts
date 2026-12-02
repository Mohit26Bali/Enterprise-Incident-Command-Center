/**
 * A major incident has no table of its own: ServiceNow keeps its summary, timeline and commander as work notes of the incident, each
 * starting with a marker (see ServiceNowMajorIncidentStore). On the incident page they are shown in words. Only the display changes:
 * the note in ServiceNow stays as it is.
 */
const MARKERS: { marker: string; text: (rest: string) => string }[] = [
  { marker: 'MI-SUMMARY:', text: (rest) => `Major incident summary: ${rest}` },
  { marker: 'MI-UPDATE:', text: (rest) => `Major incident update: ${rest}` },
  { marker: 'MI-STATUS:', text: (rest) => `Major incident status: ${rest}` },
  // what follows is ServiceNow's id of the person, which means nothing to a reader
  { marker: 'MI-COMMANDER:', text: () => 'A commander was chosen for the major incident.' },
];

export function noteText(body: string): string {
  const found = MARKERS.find((m) => body.startsWith(m.marker));
  return found ? found.text(body.slice(found.marker.length).trim()) : body;
}
