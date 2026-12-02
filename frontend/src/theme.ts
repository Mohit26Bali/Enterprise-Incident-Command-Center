import { createTheme } from '@mui/material/styles';

/**
 * The design system of the console. One place for colour, type and shape: screens use these tokens and set no colours of their own.
 *
 * - The interface is neutral (cool greys on white) with a deep teal side menu. Colour means something: the accent marks the main
 *   action, links, focus and "where you are"; urgency and status have their own fixed colours (PRIORITY_COLOR, STATUS_COLOR).
 * - One radius family (8 for controls, 12 for panels), one hairline, one spacing scale (4, 8, 12, 16, 24, 32, 48).
 * - Sentence case everywhere and nothing smaller than 13px.
 *
 * Contrast on white: INK 17:1, MUTED 6.4:1, ACCENT 7.4:1.
 */
export const INK = '#17191c';
export const MUTED = '#575e66';
export const LINE = '#e0e5e5';
export const ACCENT = '#0b5d66';
export const ACCENT_DARK = '#08464d';
export const ACCENT_TINT = '#e8f1f1';

/** Surfaces: the page behind the panels, and the quiet strip used for toolbars. */
export const PAGE = '#f4f6f6';
export const STRIP = '#fafbfb';

/** The side menu, the employee's header and the login panel. ON_DARK is the text on it (9:1), GLOW the mark of "where you are". */
export const SIDEBAR = '#0f2a2e';
export const ON_DARK = '#bdd0d2';
export const GLOW = '#5fd0c5';

/** How urgent: 1 Critical to 5 Planning. Always shown together with the number or the word. */
export const PRIORITY_COLOR: Record<number, string> = { 1: '#b3261e', 2: '#c2570c', 3: '#9a6b00', 4: '#2f6f8f', 5: '#6b7280' };

/** Where a record stands, for incidents, major incidents and problems (the dashboard bars). */
export const STATUS_COLOR: Record<string, string> = {
  NEW: '#2f6f8f',
  ASSESS: '#4a7fa8',
  IN_PROGRESS: '#9a6b00',
  ON_HOLD: '#6b7280',
  ROOT_CAUSE_ANALYSIS: '#9a6b00',
  FIX_IN_PROGRESS: '#c2570c',
  DECLARED: '#b3261e',
  MITIGATING: '#c2570c',
  RESOLVED: '#216e46',
  CLOSED: '#8b9497',
  CANCELLED: '#b5bcbe',
};

/** Kept under their old names because screens import them. */
export const NAVY = INK;
export const NAVY_LIGHT = '#3a3f45';
export const PALETTE = {
  paleSky: ACCENT_TINT,
  paleSky2: '#c9dfe0',
  steelBlue: '#9aa3a8',
  blueSlate: MUTED,
  blueSlate2: ACCENT,
} as const;

const FONT = '"Segoe UI Variable Text", "Segoe UI", system-ui, -apple-system, "Helvetica Neue", Arial, sans-serif';
const DISPLAY = '"Segoe UI Variable Display", "Segoe UI", system-ui, -apple-system, "Helvetica Neue", Arial, sans-serif';

/** The ring around whatever the keyboard is on. */
const FOCUS = { outline: `2px solid ${ACCENT}`, outlineOffset: 2 };
const PHONE = '@media (max-width: 599.95px)';

/** The few movements of the console: bars grow in, a live dot pulses, a row that just changed lights up once. */
const MOTION = {
  '@keyframes icc-grow': { from: { transform: 'scaleX(0)' }, to: { transform: 'scaleX(1)' } },
  '@keyframes icc-rise': { from: { transform: 'scaleY(0)' }, to: { transform: 'scaleY(1)' } },
  '@keyframes icc-pulse': { '0%': { transform: 'scale(1)', opacity: 0.7 }, '70%, 100%': { transform: 'scale(2.6)', opacity: 0 } },
  '@keyframes icc-flash': { from: { backgroundColor: '#cdeee9' }, to: { backgroundColor: 'transparent' } },
};

export const theme = createTheme({
  palette: {
    primary: { main: ACCENT, dark: ACCENT_DARK, contrastText: '#ffffff' },
    secondary: { main: MUTED },
    success: { main: '#216e46' },
    warning: { main: '#9a5b00' },
    error: { main: '#b3261e' },
    info: { main: '#1d5f8a' },
    background: { default: PAGE, paper: '#ffffff' },
    text: { primary: INK, secondary: MUTED },
    divider: LINE,
  },
  shape: { borderRadius: 8 },
  typography: {
    fontFamily: FONT,
    fontSize: 14,
    h3: { fontFamily: DISPLAY, fontWeight: 600, letterSpacing: '-0.02em' },
    h4: { fontFamily: DISPLAY, fontWeight: 600, fontSize: '1.75rem', letterSpacing: '-0.02em', lineHeight: 1.2 },
    h5: { fontFamily: DISPLAY, fontWeight: 600, fontSize: '1.5rem', letterSpacing: '-0.015em', lineHeight: 1.25 },
    h6: { fontWeight: 600, fontSize: '1rem', lineHeight: 1.4 },
    subtitle1: { fontWeight: 600 },
    subtitle2: { fontWeight: 600 },
    body1: { fontSize: '0.9375rem', lineHeight: 1.55 },
    body2: { fontSize: '0.875rem', lineHeight: 1.55 },
    caption: { fontSize: '0.8125rem', lineHeight: 1.45 },
  },
  components: {
    MuiCssBaseline: {
      styleOverrides: {
        ...MOTION,
        body: { fontVariantNumeric: 'tabular-nums' },
        a: { color: ACCENT, textUnderlineOffset: 3, textDecorationThickness: 1, textDecorationColor: 'rgba(11,93,102,0.35)' },
        'a:hover': { textDecorationColor: ACCENT },
        'a:focus-visible': FOCUS,
        '@media (prefers-reduced-motion: reduce)': { '*, *::before, *::after': { transitionDuration: '0.01ms !important', animationDuration: '0.01ms !important', animationIterationCount: '1 !important' } },
      },
    },
    MuiButtonBase: { styleOverrides: { root: { '&.Mui-focusVisible': FOCUS } } },
    // Two looks only: one filled button for the main action, one outlined for everything else.
    MuiButton: {
      defaultProps: { disableElevation: true },
      styleOverrides: {
        root: { textTransform: 'none', fontWeight: 600, minHeight: 38, paddingLeft: 16, paddingRight: 16, transition: 'background-color .15s, border-color .15s, transform .1s', '&:active': { transform: 'translateY(1px)' }, [PHONE]: { minHeight: 44 } },
        sizeSmall: { minHeight: 32, paddingLeft: 10, paddingRight: 10, [PHONE]: { minHeight: 44 } },
        sizeLarge: { minHeight: 44 },
      },
      variants: [
        { props: { variant: 'outlined', color: 'primary' }, style: { color: INK, borderColor: '#c9c8c1', backgroundColor: '#fff', '&:hover': { borderColor: INK, backgroundColor: '#fff' } } },
        { props: { variant: 'outlined', color: 'inherit' }, style: { borderColor: '#c9c8c1', '&:hover': { borderColor: INK } } },
      ],
    },
    MuiToggleButton: { styleOverrides: { root: { textTransform: 'none', fontWeight: 600, color: MUTED, borderColor: LINE, paddingLeft: 14, paddingRight: 14, '&.Mui-selected, &.Mui-selected:hover': { backgroundColor: ACCENT_TINT, color: ACCENT_DARK } } } },
    MuiPaper: { defaultProps: { variant: 'outlined' }, styleOverrides: { rounded: { borderRadius: 12 } } },
    MuiTextField: { defaultProps: { size: 'small' } },
    MuiOutlinedInput: { styleOverrides: { root: { backgroundColor: '#fff', '& .MuiOutlinedInput-notchedOutline': { borderColor: '#cfcec7' }, '&:hover .MuiOutlinedInput-notchedOutline': { borderColor: '#8f9298' } } } },
    MuiChip: { styleOverrides: { root: { fontWeight: 600, borderRadius: 6 }, sizeSmall: { fontSize: 13, height: 24 } } },
    MuiTableCell: {
      styleOverrides: {
        root: { paddingTop: 12, paddingBottom: 12, borderBottomColor: LINE },
        sizeSmall: { paddingLeft: 10, paddingRight: 10, '&:first-of-type': { paddingLeft: 16 }, '&:last-of-type': { paddingRight: 16 } },
        head: { fontWeight: 600, fontSize: 13, color: MUTED, backgroundColor: '#fff', whiteSpace: 'nowrap', paddingTop: 10, paddingBottom: 10 },
      },
    },
    MuiTableRow: { styleOverrides: { root: { '&.MuiTableRow-hover:hover': { backgroundColor: '#f4f8f8' } } } },
    MuiTab: { styleOverrides: { root: { textTransform: 'none', fontWeight: 600, minHeight: 44 } } },
    MuiDialog: { styleOverrides: { paper: { borderRadius: 12 } } },
    MuiDialogTitle: { styleOverrides: { root: { fontSize: '1.125rem', fontWeight: 600 } } },
    MuiAlert: { styleOverrides: { root: { borderRadius: 8 } } },
    MuiLinearProgress: { styleOverrides: { root: { height: 2 } } },
    MuiTooltip: { styleOverrides: { tooltip: { fontSize: 13, backgroundColor: INK } } },
  },
});
