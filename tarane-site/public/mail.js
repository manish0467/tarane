const form = document.querySelector('#mail-form');
const result = document.querySelector('#mail-result');
const submit = form.querySelector('button');
const link = /^#(confirm|remove)=([a-f0-9-]+)$/.exec(location.hash);
window.addEventListener('hashchange', () => {
  if (/^#(confirm|remove)=/.test(location.hash)) location.reload();
});
if (link) {
  history.replaceState(null, '', '#updates');
  form.querySelector('fieldset').disabled = true;
  form.querySelector('fieldset').hidden = true;
  submit.textContent = link[1] === 'confirm' ? 'Confirm my email' : 'Remove my address';
  document.querySelector('#updates').scrollIntoView();
}
form.addEventListener('submit', async event => {
  event.preventDefault();
  submit.disabled = true;
  result.textContent = 'Sending…';
  const data = link ? { action: link[1], token: link[2] } :
    { action: 'join', ...Object.fromEntries(new FormData(form)) };
  try {
    const response = await fetch('/api/mail', {
      method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(data),
    });
    if (response.status === 202) {
      form.reset();
      result.textContent = 'Request received. New requests get a confirmation email in the next batch. Check your spam folder too.';
    } else if (response.status === 204) {
      result.textContent = link[1] === 'confirm' ? 'Confirmed. You’ll get one announcement.' : 'Your address was removed for this notice.';
      form.hidden = true;
    } else if (response.status === 410) {
      result.textContent = 'This link has expired or was already used.';
    } else if (response.status === 429) {
      result.textContent = 'Too many requests. Try again in a minute.';
    } else if (response.status === 400) {
      result.textContent = 'Check your email address and selection.';
    } else throw new Error();
  } catch {
    result.textContent = 'Email updates are unavailable right now. Please try again later.';
  } finally {
    submit.disabled = false;
  }
});
