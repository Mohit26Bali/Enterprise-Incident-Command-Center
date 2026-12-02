import { Alert, Box, Chip, Skeleton, Stack } from '@mui/material';
import { PRIORITY_COLOR, STATUS_COLOR } from '../theme';
import { ApiError } from '../api/errors';
import type { IncidentState } from '../api/incidents';
import type { MajorStatus } from '../api/majorIncidents';
import type { ActionStatus, ProblemStatus } from '../api/problems';
import { MAJOR_STATUS_LABEL } from '../pages/major/rules';
import { ACTION_STATUS_LABEL, PROBLEM_STATUS_LABEL } from '../pages/problems/rules';
import { PRIORITY_LABEL, STATE_LABEL } from '../pages/incidents/rules';

/** Shows the message of a failed call. A 503 (a service is down) is a warning because trying again may work. */
export function ErrorAlert({ error }: { error: unknown }) {
  if (!error) return null;
  const apiError = error instanceof ApiError ? error : null;
  const message = error instanceof Error ? error.message : 'Something went wrong.';
  return (
    <Alert severity={apiError?.isUnavailable ? 'warning' : 'error'} sx={{ mb: 2 }}>
      {message}
      {apiError?.correlationId ? ` (reference ${apiError.correlationId})` : ''}
    </Alert>
  );
}

/** A dot with a ring that widens and fades: something is going on right now. Decoration only, the words beside it say what. */
export function LiveDot({ color }: { color: string }) {
  return (
    <Box
      component="span"
      aria-hidden
      sx={{ position: 'relative', display: 'inline-block', width: 8, height: 8, borderRadius: '50%', bgcolor: color, flexShrink: 0, '&::after': { content: '""', position: 'absolute', inset: 0, borderRadius: '50%', bgcolor: color, animation: 'icc-pulse 1.8s ease-out infinite' } }}
    />
  );
}

/** Grey bars in the shape of a list, shown until the first answer arrives. */
export function ListSkeleton({ rows = 6 }: { rows?: number }) {
  return (
    <Stack aria-hidden spacing={1} sx={{ px: 2, py: 1.5 }}>
      {Array.from({ length: rows }, (_, i) => (
        <Skeleton key={i} variant="rounded" height={32} animation="wave" />
      ))}
    </Stack>
  );
}

/** The style of a list row whose record changed in the last minute: it lights up once. Give the row a key that includes the time. */
export function changedRowStyle(updatedAt: string | null | undefined) {
  const age = Date.now() - new Date(updatedAt ?? '').getTime();
  return age < 60_000 ? { animation: 'icc-flash 2.4s ease-out' } : {};
}

type Tone = 'neutral' | 'info' | 'warning' | 'success' | 'danger' | 'high';

/** Background and text of a status tag. The word always says the status; the colour only helps to scan. */
const TONE: Record<Tone, { bg: string; fg: string }> = {
  neutral: { bg: '#efeee9', fg: '#44494f' },
  info: { bg: '#e6f0f7', fg: '#15496d' },
  warning: { bg: '#fdf0d8', fg: '#7a4700' },
  success: { bg: '#e3f1e8', fg: '#17573a' },
  danger: { bg: '#fbe9e7', fg: '#93201a' },
  high: { bg: '#fdebdc', fg: '#8f3d05' },
};

function Tag({ tone, label }: { tone: Tone; label: string }) {
  return <Chip size="small" label={label} sx={{ bgcolor: TONE[tone].bg, color: TONE[tone].fg }} />;
}

const STATE_TONE: Record<IncidentState, Tone> = { NEW: 'info', IN_PROGRESS: 'warning', ON_HOLD: 'neutral', RESOLVED: 'success', CLOSED: 'neutral', CANCELLED: 'neutral' };

export function StateChip({ state }: { state: IncidentState }) {
  return <Tag tone={STATE_TONE[state]} label={STATE_LABEL[state]} />;
}

const PRIORITY_TONE: Record<number, Tone> = { 1: 'danger', 2: 'high', 3: 'warning', 4: 'info', 5: 'neutral' };

export function PriorityChip({ priority }: { priority: number }) {
  return <Tag tone={PRIORITY_TONE[priority] ?? 'neutral'} label={`P${priority} ${PRIORITY_LABEL[priority] ?? ''}`.trim()} />;
}

/** "5m ago", "3h ago", "29d ago": how long ago, for lists where the exact time is in the tooltip. */
export function timeAgo(value: string | null | undefined, now: number = Date.now()): string {
  if (!value) return '-';
  const then = new Date(value).getTime();
  if (Number.isNaN(then)) return value;
  const minutes = Math.max(0, Math.floor((now - then) / 60000));
  if (minutes < 1) return 'just now';
  if (minutes < 60) return `${minutes}m ago`;
  if (minutes < 60 * 24) return `${Math.floor(minutes / 60)}h ago`;
  return `${Math.floor(minutes / 1440)}d ago`;
}

/** Priority in a list: a dot in the priority's colour before the number and word (the colour alone never carries the meaning). */
export function PriorityDot({ priority }: { priority: number }) {
  return (
    <Box component="span" sx={{ display: 'inline-flex', alignItems: 'center', gap: 0.75, whiteSpace: 'nowrap', fontWeight: priority === 1 ? 600 : 400, color: priority === 1 ? PRIORITY_COLOR[1] : 'inherit' }}>
      <Box component="span" aria-hidden sx={{ width: 10, height: 10, borderRadius: '50%', bgcolor: PRIORITY_COLOR[priority] ?? PRIORITY_COLOR[5] }} />
      {`${priority} - ${PRIORITY_LABEL[priority] ?? ''}`}
    </Box>
  );
}

/** The backend sends dates without a time zone (local server time), so they are shown as they are: 2026-11-24 16:41:06. */
export function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  const p = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${p(date.getMonth() + 1)}-${p(date.getDate())} ${p(date.getHours())}:${p(date.getMinutes())}:${p(date.getSeconds())}`;
}

const MAJOR_TONE: Record<MajorStatus, Tone> = { DECLARED: 'danger', MITIGATING: 'warning', RESOLVED: 'success', CLOSED: 'neutral' };

export function MajorStatusChip({ status }: { status: MajorStatus }) {
  const active = status === 'DECLARED' || status === 'MITIGATING';
  return (
    <Box component="span" sx={{ display: 'inline-flex', alignItems: 'center', gap: 1 }}>
      {active && <LiveDot color={STATUS_COLOR[status]} />}
      <Tag tone={MAJOR_TONE[status]} label={MAJOR_STATUS_LABEL[status]} />
    </Box>
  );
}

const PROBLEM_TONE: Record<ProblemStatus, Tone> = { NEW: 'info', ASSESS: 'info', ROOT_CAUSE_ANALYSIS: 'warning', FIX_IN_PROGRESS: 'warning', RESOLVED: 'success', CLOSED: 'neutral' };

export function ProblemStatusChip({ status }: { status: ProblemStatus }) {
  return <Tag tone={PROBLEM_TONE[status]} label={PROBLEM_STATUS_LABEL[status]} />;
}

export function ActionStatusChip({ status }: { status: ActionStatus }) {
  return <Tag tone={status === 'DONE' ? 'success' : 'warning'} label={ACTION_STATUS_LABEL[status]} />;
}
