import { useState } from 'react';
import { NavLink, Outlet } from 'react-router-dom';
import {
  AppBar,
  Box,
  Button,
  Chip,
  Container,
  Drawer,
  IconButton,
  List,
  ListItemButton,
  ListItemIcon,
  ListItemText,
  Toolbar,
  Typography,
  useMediaQuery,
} from '@mui/material';
import { useTheme } from '@mui/material/styles';
import { useAuth } from '../auth/AuthContext';
import { ROLE_LABEL, menuFor } from '../auth/access';
import { LiveUpdates } from '../components/LiveUpdates';
import { NavIcon } from '../components/icons';
import { ACCENT, GLOW, INK, ON_DARK, SIDEBAR } from '../theme';

const DRAWER_WIDTH = 232;

// Menu entries on the dark side menu: quiet until pointed at; the open page is lifted and marked by a bright bar.
const navItem = {
  color: ON_DARK,
  borderRadius: 1,
  mb: 0.5,
  position: 'relative',
  transition: 'background-color .15s, color .15s',
  '&:hover': { bgcolor: 'rgba(255,255,255,0.07)', color: '#fff' },
  '&.active, &.active:hover': { bgcolor: 'rgba(255,255,255,0.12)', color: '#fff' },
  '&.active::before': { content: '""', position: 'absolute', left: 0, top: 8, bottom: 8, width: 3, borderRadius: 2, bgcolor: GLOW },
  '&.Mui-focusVisible': { outline: `2px solid ${GLOW}`, outlineOffset: -2 },
};

/** The product name with its mark: a ring around a point, the thing a command centre watches. */
function Brand({ compact = false, onDark = false }: { compact?: boolean; onDark?: boolean }) {
  const mark = onDark ? GLOW : ACCENT;
  return (
    <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.25, minWidth: 0 }}>
      <Box aria-hidden sx={{ width: 28, height: 28, borderRadius: '50%', border: `3px solid ${mark}`, display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0 }}>
        <Box sx={{ width: 8, height: 8, borderRadius: '50%', bgcolor: mark }} />
      </Box>
      <Typography component="div" noWrap sx={{ fontWeight: 600, fontSize: { xs: 15, md: 17 }, letterSpacing: '-0.01em', color: onDark ? '#fff' : INK }}>
        {compact ? 'ICC' : 'Incident Command Center'}
      </Typography>
    </Box>
  );
}

/** The first thing the keyboard reaches: it jumps over the menu. */
function SkipLink() {
  return (
    <Box component="a" href="#content" sx={{ position: 'absolute', left: -9999, top: 8, zIndex: 2000, bgcolor: '#fff', border: 1, borderColor: 'primary.main', borderRadius: 1, px: 2, py: 1, '&:focus': { left: 8 } }}>
      Skip to content
    </Box>
  );
}

/**
 * The employee's frame: a dark top bar with the product name and three links, no side menu. Employees only report
 * and follow incidents, so the console menu would be mostly empty for them.
 */
function PortalShell() {
  const { user, logout } = useAuth();
  if (!user) return null;
  return (
    <Box sx={{ minHeight: '100vh', bgcolor: 'background.default' }}>
      <SkipLink />
      <Box component="header" sx={{ bgcolor: SIDEBAR, color: '#fff', '& a:focus-visible, & button.Mui-focusVisible': { outlineColor: GLOW } }}>
        <Container maxWidth="lg" sx={{ display: 'flex', alignItems: 'center', gap: 2, flexWrap: 'wrap', py: 1.5 }}>
          <Box sx={{ mr: 'auto' }}>
            <Brand onDark />
          </Box>
          <Box role="navigation" aria-label="Main menu" sx={{ display: 'flex', gap: 0.5, flexWrap: 'wrap', order: { xs: 3, md: 0 }, width: { xs: '100%', md: 'auto' } }}>
            {menuFor(user.role).map((item) => (
              <Button key={item.path} component={NavLink} to={item.path} end color="inherit" sx={{ color: ON_DARK, '&:hover': { bgcolor: 'rgba(255,255,255,0.07)', color: '#fff' }, '&.active': { bgcolor: 'rgba(255,255,255,0.14)', color: '#fff' } }}>
                {item.label}
              </Button>
            ))}
          </Box>
          <Typography data-testid="who" sx={{ display: { xs: 'none', md: 'block' }, fontSize: 14, fontWeight: 600 }}>
            {user.fullName}
          </Typography>
          <Chip label={ROLE_LABEL[user.role]} size="small" sx={{ display: { xs: 'none', sm: 'inline-flex' }, bgcolor: 'rgba(255,255,255,0.14)', color: '#fff' }} />
          <Button variant="outlined" onClick={logout} sx={{ whiteSpace: 'nowrap' }}>
            Log out
          </Button>
        </Container>
      </Box>
      <Container maxWidth="lg" component="main" id="content" sx={{ py: 4 }}>
        <Outlet />
      </Container>
    </Box>
  );
}

/** The frame of every logged-in page: top bar with the user and logout, the role's menu, and the page itself. */
export function AppShell() {
  const { user, logout } = useAuth();
  const theme = useTheme();
  const permanent = useMediaQuery(theme.breakpoints.up('md'));
  const [open, setOpen] = useState(false);
  if (!user) return null;
  if (user.role === 'EMPLOYEE') {
    return (
      <>
        <PortalShell />
        <LiveUpdates />
      </>
    );
  }

  const menu = (
    <Box role="navigation" aria-label="Main menu" sx={{ width: DRAWER_WIDTH }}>
      <Toolbar />
      <List sx={{ px: 1.5, py: 2 }}>
        {menuFor(user.role).map((item) =>
          item.ready ? (
            <ListItemButton key={item.path + item.label} component={NavLink} to={item.path} end onClick={() => setOpen(false)} sx={navItem}>
              <ListItemIcon sx={{ minWidth: 36, color: 'inherit' }}>
                <NavIcon path={item.path} />
              </ListItemIcon>
              <ListItemText primary={item.label} />
            </ListItemButton>
          ) : (
            <ListItemButton key={item.path + item.label} component={NavLink} to={item.path} end onClick={() => setOpen(false)} sx={navItem}>
              <ListItemIcon sx={{ minWidth: 36, color: 'inherit' }}>
                <NavIcon path={item.path} />
              </ListItemIcon>
              <ListItemText primary={item.label} />
              <Chip size="small" label="soon" variant="outlined" sx={{ color: 'inherit' }} />
            </ListItemButton>
          ),
        )}
      </List>
    </Box>
  );

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh', bgcolor: 'background.default' }}>
      <SkipLink />
      <LiveUpdates />
      <AppBar position="fixed" color="inherit" elevation={0} sx={{ zIndex: (t) => t.zIndex.drawer + 1, bgcolor: '#fff', color: INK, borderBottom: 1, borderColor: 'divider' }}>
        <Toolbar>
          {!permanent && (
            <IconButton color="inherit" edge="start" aria-label="Open the menu" onClick={() => setOpen(true)} sx={{ mr: 1, fontSize: 16 }}>
              Menu
            </IconButton>
          )}
          <Box sx={{ flexGrow: 1, minWidth: 0 }}>
            <Brand compact={!permanent} />
          </Box>
          {permanent && (
            <Typography sx={{ mr: 1.5, fontSize: 14, fontWeight: 600 }} data-testid="who">
              {user.fullName}
            </Typography>
          )}
          <Chip label={ROLE_LABEL[user.role]} size="small" sx={{ mr: 2, display: { xs: 'none', sm: 'inline-flex' } }} />
          <Button variant="outlined" onClick={logout} sx={{ whiteSpace: 'nowrap', flexShrink: 0 }}>
            Log out
          </Button>
        </Toolbar>
      </AppBar>

      <Drawer
        variant={permanent ? 'permanent' : 'temporary'}
        open={permanent || open}
        onClose={() => setOpen(false)}
        ModalProps={{ keepMounted: true }}
        sx={{ width: permanent ? DRAWER_WIDTH : 0, flexShrink: 0, '& .MuiDrawer-paper': { width: DRAWER_WIDTH, boxSizing: 'border-box', overflowX: 'hidden', bgcolor: SIDEBAR, border: 0 } }}
      >
        {menu}
      </Drawer>

      <Box component="main" id="content" sx={{ flexGrow: 1, minWidth: 0 }}>
        <Toolbar />
        <Container maxWidth="lg" sx={{ py: 4, px: { xs: 2, md: 4 } }}>
          <Outlet />
        </Container>
      </Box>
    </Box>
  );
}
