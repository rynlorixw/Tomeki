'use strict';

const $ = s => document.querySelector(s);
const all = s => [...document.querySelectorAll(s)];
const books = [
  [641253, 'Lookism', 128, 'Action'],
  [783888, 'Reality Quest', 64, 'Action'],
  [769209, 'Return of the Blossoming Blade', 42, 'Fantasy'],
  [747271, 'Nano Machine', 97, 'Fantasy'],
  [766563, 'Hero Killer', 73, 'Action'],
  [827335, 'Juvenile Prison', 31, 'Action'],
  [747269, 'Omniscient Reader', 85, 'Fantasy'],
  [808804, 'Rental Hero', 14, 'Action'],
  [821195, "The Reborn Young Lord Is an Assassin", 28, 'Fantasy'],
  [730656, 'The Boy of Death', 51, 'Fantasy']
].map(([id, title, chapter, genre]) => ({
  id, title, chapter, genre, cover: 'assets/covers/' + id + '.jpg',
  url: 'https://comic.naver.com/webtoon/list?titleId=' + id
}));

const favorite = new Set([783888, 769209, 747269]);
let selected = books[0], matches = books, order = books, filter = 'all', genre = 'Action';
const mobile = window.matchMedia('(max-width: 720px)');
const input = $('.search input');
const cards = new Map();
function buttonState(button, on) {
  button.setAttribute('aria-pressed', String(on));
}
for (const book of books) {
  const li = document.createElement('li');
  const link = document.createElement('a');
  link.href = book.url;
  link.target = '_blank';
  link.rel = 'noopener';
  link.textContent = book.title;
  li.append(link);
  $('#art ul').append(li);

  const button = document.createElement('button');
  button.className = 'book';
  button.innerHTML = '<span class="cover"><img alt=""></span><span class="name"></span><span class="progress"></span>';
  button.querySelector('img').src = book.cover;
  button.querySelector('.name').textContent = book.title;
  button.querySelector('.progress').textContent = 'Ch. ' + book.chapter;
  button.title = book.title;
  button.addEventListener('click', () => {
    select(book);
    if (mobile.matches) {
      $('#source').focus({preventScroll: true});
      $('.handset').scrollIntoView({block: 'center'});
    }
  });
  cards.set(book, button);
  $('.books').append(button);
}

function select(book) {
  const image = $('.jacket img');
  if (book !== selected) {
    const next = new Image();
    next.alt = '';
    next.src = book.cover;
    image.replaceWith(next);
  }
  selected = book;
  for (const [entry, button] of cards) buttonState(button, entry === book);
  $('.details h3').textContent = book.title;
  $('.details h3').classList.toggle('long', book.title.length > 14);
  $('.chapter strong').textContent = 'Ch. ' + book.chapter;
  $('#source').href = book.url;
  buttonState($('#favorite'), favorite.has(book.id));
  $('.browse span').textContent = String(matches.indexOf(book) + 1).padStart(2, '0') + ' / ' + matches.length;
  for (const arrow of all('.browse button, #previous')) arrow.disabled = matches.length < 2;
}

function refresh() {
  const query = input.value.trim().toLowerCase();
  matches = [];
  for (const book of order) {
    const button = cards.get(book);
    const included = filter === 'favorites' ? favorite.has(book.id)
      : filter === 'collections' ? book.genre === genre : true;
    button.hidden = !(included && book.title.toLowerCase().includes(query));
    if (!button.hidden) matches.push(book);
  }
  $('.empty').hidden = !!matches.length;
  $('.handset').hidden = !matches.length;
  if (matches.length) select(matches.includes(selected) ? selected : matches[0]);
  else for (const button of cards.values()) buttonState(button, false);
}
function setFilter(value) {
  filter = value;
  input.value = '';
  for (const button of all('.rail button')) buttonState(button, button.dataset.filter === value);
  $('.groups').hidden = filter !== 'collections';
  $('.shelf h2').textContent = {all:'My library', favorites:'Favorites', collections:'Collections'}[filter];
  refresh();
}
function step(delta) {
  if (matches.length > 1) select(matches[(matches.indexOf(selected) + matches.length + delta) % matches.length]);
}
input.addEventListener('input', refresh);
$('.empty button').onclick = () => { setFilter('all'); input.focus(); };
for (const button of all('.rail button')) button.onclick = () => setFilter(button.dataset.filter);
for (const button of all('.groups button')) button.onclick = () => {
  genre = button.textContent;
  for (const item of all('.groups button')) buttonState(item, item === button);
  refresh();
};
$('#favorite').onclick = () => {
  if (favorite.has(selected.id)) favorite.delete(selected.id);
  else favorite.add(selected.id);
  refresh();
};
$('#sort').onclick = () => {
  const sort = $('#sort');
  const byName = sort.getAttribute('aria-pressed') !== 'true';
  buttonState(sort, byName);
  sort.title = byName ? 'Restore original order' : 'Sort by title';
  sort.setAttribute('aria-label', sort.title);
  order = byName ? [...books].sort((a,b) => a.title.localeCompare(b.title)) : books;
  for (const book of order) $('.books').append(cards.get(book));
  refresh();
};
$('#previous').onclick = $('.browse button:first-child').onclick = () => step(-1);
$('.browse button:last-child').onclick = () => step(1);
select(selected);

const dialog = $('dialog');
function showDialog(kind) {
  const credits = kind === 'credits';
  $('#modal-title').textContent = credits ? 'Cover credits' : 'Get Tomeki';
  $('#downloads').hidden = credits;
  $('#art').hidden = !credits;
  dialog.showModal();
  dialog.scrollTop = 0;
}
$('#choose').onclick = () => showDialog('downloads');
$('#credits').onclick = () => showDialog('credits');
$('.dismiss').onclick = $('.help').onclick = () => dialog.close();
dialog.onclick = event => {
  if (event.target !== dialog) return;
  const rect = dialog.getBoundingClientRect();
  if (event.clientX < rect.left || event.clientX > rect.right ||
      event.clientY < rect.top || event.clientY > rect.bottom) dialog.close();
};
function toggleNav(open) {
  $('.menu').setAttribute('aria-expanded', String(open));
  $('.menu use').setAttribute('href', open ? '#close' : '#bars');
  $('#navigation').classList.toggle('open', open);
}
$('.menu').onclick = () => toggleNav(!$('#navigation').classList.contains('open'));
document.addEventListener('click', e => {
  if (!e.target.closest('.menu')) toggleNav(false);
});
document.addEventListener('keydown', e => {
  if (e.key === 'Escape' && $('#navigation').classList.contains('open')) {
    toggleNav(false);
    $('.menu').focus();
  }
});

// The links also open the originals without JavaScript.
const shots = all('.shots a');
const viewer = $('#viewer');
const photo = viewer.querySelector('img');
const [back, forward, closeViewer] = viewer.querySelectorAll('button');
let current = 0;
function showShot(index) {
  current = (index + shots.length) % shots.length;
  const link = shots[current];
  const title = link.textContent.trim();
  photo.alt = link.querySelector('img')?.alt || title;
  photo.src = link.href;
  photo.parentElement.href = link.href;
  viewer.querySelector('span').textContent = title + ' (' + (current + 1) + '/' + shots.length + ')';
  if (!viewer.open) viewer.showModal();
}
shots.forEach((link, i) => link.addEventListener('click', event => {
  if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
  event.preventDefault();
  showShot(i);
}));
$('#all-shots').onclick = () => showShot(0);
$('#shot-credits').onclick = () => showDialog('credits');
back.onclick = () => showShot(current - 1);
forward.onclick = () => showShot(current + 1);
closeViewer.onclick = () => viewer.close();
viewer.addEventListener('keydown', event => {
  if (event.key === 'ArrowLeft') back.click();
  if (event.key === 'ArrowRight') forward.click();
});
viewer.addEventListener('click', event => {
  if (event.target === viewer) viewer.close();
});
