// Logs in each of the seven ICC users through the SPARE Assignment service (login checked in ServiceNow, D43) and shows
// the role and team they got from their ServiceNow groups. It also tries three logins that must be refused.
// Start the spare first:  powershell -File scripts\start-identity-spare.ps1
// It never prints a password or a token. Environment: SPARE (default http://localhost:18082), ICC_DEMO_PASSWORD.
const SPARE = process.env.SPARE || 'http://localhost:18082';
const PASSWORD = process.env.ICC_DEMO_PASSWORD || 'Icc@Demo2026';

const EXPECTED = [
  ['mohit@icc.com', 'ADMIN', null],
  ['priya@icc.com', 'SUPPORT_ENGINEER', 'Service Desk'],
  ['sai@icc.com', 'SUPPORT_ENGINEER', 'Network'],
  ['sachin@icc.com', 'SUPPORT_ENGINEER', 'Database'],
  ['vinod@icc.com', 'SUPPORT_ENGINEER', 'Applications'],
  ['ananya@icc.com', 'EMPLOYEE', null],
  ['rohan@icc.com', 'EMPLOYEE', null],
];

let failed = 0;
const note = (ok, text) => { if (!ok) failed++; console.log((ok ? 'PASS ' : 'FAIL ') + text); };

async function login(username, password) {
  try {
    const res = await fetch(SPARE + '/api/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username, password }) });
    const body = await res.json().catch(() => null);
    return { status: res.status, body };
  } catch (e) {
    return { status: 0, body: { message: e.cause?.code || e.message } };
  }
}

console.log('Logins that must work (the password is checked in ServiceNow)');
for (const [email, role, team] of EXPECTED) {
  const r = await login(email, PASSWORD);
  if (r.status !== 200) { note(false, `${email}: HTTP ${r.status} ${r.body?.message ?? ''}`); continue; }
  const u = r.body.user;
  note(u.role === role, `${email}: role ${u.role} (expected ${role}), name "${u.fullName}"${team ? ', team id ' + u.teamId : ''}`);
}

console.log('\nLogins that must be refused');
const wrong = await login('sai@icc.com', 'not-the-password');
note(wrong.status === 401, `wrong password answers HTTP ${wrong.status} (expected 401)`);
const unknown = await login('nobody@icc.com', PASSWORD);
note(unknown.status === 401, `unknown user answers HTTP ${unknown.status} (expected 401)`);
const empty = await login('sai@icc.com', '');
note(empty.status === 400 || empty.status === 401, `empty password answers HTTP ${empty.status} (expected 400 or 401)`);

console.log(failed === 0 ? '\nALL CHECKS PASSED' : `\n${failed} CHECK(S) FAILED`);
process.exit(failed === 0 ? 0 : 1);
