const STEPS = [
  ['Welcome to SeePDF', 'Open a PDF from your device or drop it on this page. It opens instantly and never leaves your device.'],
  ['Read comfortably', 'Scroll to read. Pinch, or hold Ctrl and scroll, to zoom. Double tap to zoom in and use the page buttons at the bottom. Tap the page to hide the toolbars.'],
  ['Search and jump', 'Open the menu in the viewer to search the text or go to a page.'],
  ['Make it yours', 'The gear on this screen changes the theme and zoom. Install SeePDF to use it offline. On Android you can also download the native app.']
];
const KEY = 'seepdf-tour-done';

function seen() {
  try {
    return localStorage.getItem(KEY) === '1';
  } catch {
    return true;
  }
}

function finish() {
  try {
    localStorage.setItem(KEY, '1');
  } catch {
    return;
  }
}

function open() {
  let index = 0;
  const dialog = document.createElement('dialog');
  dialog.className = 'tour';
  dialog.setAttribute('aria-labelledby', 'tour-title');
  dialog.innerHTML = '<h2 id="tour-title"></h2><p id="tour-text"></p><p class="tour-dots" aria-hidden="true"></p><div class="tour-actions"><button type="button" data-back>Back</button><button type="button" data-skip>Skip</button><button type="button" data-next class="primary">Next</button></div>';
  const title = dialog.querySelector('#tour-title');
  const text = dialog.querySelector('#tour-text');
  const dots = dialog.querySelector('.tour-dots');
  const back = dialog.querySelector('[data-back]');
  const next = dialog.querySelector('[data-next]');
  const render = () => {
    title.textContent = STEPS[index][0];
    text.textContent = STEPS[index][1];
    dots.textContent = STEPS.map((_, i) => (i === index ? '●' : '○')).join(' ');
    back.hidden = index === 0;
    next.textContent = index === STEPS.length - 1 ? 'Done' : 'Next';
  };
  back.addEventListener('click', () => {
    index -= 1;
    render();
  });
  next.addEventListener('click', () => {
    if (index === STEPS.length - 1) dialog.close();
    else {
      index += 1;
      render();
    }
  });
  dialog.querySelector('[data-skip]').addEventListener('click', () => dialog.close());
  dialog.addEventListener('close', () => {
    finish();
    dialog.remove();
  });
  document.body.append(dialog);
  render();
  dialog.showModal();
}

document.getElementById('tour-btn')?.addEventListener('click', open);
if (!seen()) setTimeout(open, 700);
