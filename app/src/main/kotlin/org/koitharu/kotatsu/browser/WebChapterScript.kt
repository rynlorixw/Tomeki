package org.koitharu.kotatsu.browser

import kotlinx.serialization.json.JsonPrimitive

/** Focus the site's own image nodes. No URLs, pixels or page content cross the WebView boundary. */
internal object WebChapterScript {
    fun show(url: String, manual: Boolean): String {
        val strip = BrowserRules.page(url)?.let(BrowserRules::usesChapterStrip) == true
        return command(url, if (manual) "manual" else "auto", INSTALL, strip)
    }
    fun hide(url: String) = command(url, "hide")
    fun resume(url: String) = command(url, "resume")
    fun close(url: String) = command(url, "close")
    fun active(url: String) = command(url, "active")

    private fun command(url: String, action: String, install: String = "null", strip: Boolean = false) = """
        (function(url, action, marker, install) {
            try {
                const key = Symbol.for(marker);
                const current = document[key];
                if (current && typeof current !== 'function') return false;
                const live = current && current('active');
                if (location.href !== url || !/^https?:$/.test(location.protocol)) return false;
                if (live) return current(action) === true;
                if (!install || !document.body) return false;
                return install(key, marker, url, action === 'manual', $strip);
            } catch (_) { return false; }
        })(${JsonPrimitive(url)}, '$action', 'data-tomeki-chapter-focus', $install)
    """

    private const val INSTALL = """
        function(key, marker, url, manual, useStrip) {
            if (!manual && /^#(?:comments?|wpd|respond|disqus_thread)/i.test(location.hash)) return false;
            const chapter = /(?:^|[\s/_.?&=-])(?:chapter|chap|ch|episode|ep)[\s#./_=-]*\d/i;
            const chapterUrl = chapter.test(location.pathname + location.search);
            const numbered = chapterUrl || chapter.test(document.title);
            const reader = '.reading-content, #readerarea, .reader-area, #chapter-images, .chapter-images, ' +
                '#chapter-content, .chapter-content, .chapter-pages, #comic-reader, .comic-reader, ' +
                '#manga-reader, .manga-reader, #webtoon, [data-reader]';
            const excluded = 'header, footer, nav, aside, form, button, a[href], [hidden], [aria-hidden=true], ' +
                '[inert], [role=banner], [role=navigation], [role=dialog]';
            const junk = /(?:^|[\s/_.-])(?:ads?|advert\w*|sponsor\w*|banners?|promos?|avatar\w*|logo|icons?|covers?|thumb\w*|recommend\w*|related|suggest\w*|comments?|sidebar|locked|paywall)(?:[\s/_.-]|$)/i;
            const visible = el => el.getClientRects().length && getComputedStyle(el).visibility === 'visible';
            function blocked() {
                if (Array.from(document.querySelectorAll(
                    'dialog[open], [aria-modal=true], .paywall, #paywall, #challenge-form, .chapter-locked'
                )).some(visible)) return true;
                // An unlabelled interstitial may cover already loaded images.
                let el = document.elementFromPoint(innerWidth / 2, innerHeight / 2);
                for (; el && el !== document.body; el = el.parentElement) {
                    if (getComputedStyle(el).position === 'fixed') return true;
                }
                return false;
            }
            if (document.images.length > 1500) return false;
            // Leave the site's first-visit tutorial in place for the user to dismiss.
            if (useStrip && document.querySelector('#images') &&
                /Reader controls\s*Tap the page to show or hide/i.test(document.body.innerText)) return 'tips';
            if (blocked()) return false;

            // Keep the live strip intact, including placeholders the site fills while scrolling.
            const strip = useStrip && document.querySelector('#images');
            if (useStrip && !strip) return false;
            // Keep a single contiguous container. Never join unrelated illustrations across the page.
            const groups = new Map();
            for (const img of document.images) {
                if (img.closest(excluded) || !visible(img)) continue;
                const src = img.currentSrc || img.getAttribute('src') || '';
                const lazy = img.getAttribute('data-src') || img.getAttribute('data-lazy-src') ||
                    img.getAttribute('data-original') || (!img.complete && src);
                const loaded = img.naturalWidth >= 320 && img.naturalHeight >= 240;
                if (!loaded && (!lazy || (img.naturalWidth > 32 && img.naturalWidth < 320))) continue;
                if (junk.test((lazy || src).split(/[?#]/)[0]) || junk.test(img.alt)) continue;
                if (strip && !strip.contains(img)) continue;
                const known = strip || img.closest(reader);
                if (!known && !chapterUrl && !manual) continue;
                let root = known || img.parentElement;
                while (!known && root !== document.body && root.childElementCount === 1) root = root.parentElement;
                if (!known && root === document.body && !numbered) continue;
                let allowed = true;
                for (let el = img; el && el !== document.body; el = el.parentElement) {
                    const css = getComputedStyle(el);
                    if (junk.test(el.id + ' ' + el.className) || css.opacity === '0' ||
                        css.position === 'fixed' || css.filter.includes('blur(')) {
                        allowed = false;
                        break;
                    }
                }
                if (!allowed || (loaded && (img.width < Math.min(220, innerWidth / 2) || img.height < 90))) continue;
                if (!groups.has(root)) groups.set(root, {known, pages: [], loaded: 0, seen: new Set()});
                const group = groups.get(root);
                if (group.seen.has(lazy || src)) continue;
                group.seen.add(lazy || src);
                group.pages.push(img);
                if (loaded) group.loaded++;
            }
            const candidates = Array.from(groups.values()).filter(g => {
                if (!g.loaded) return false;
                if (strip) return true;
                if (manual) return g.pages.length >= 2 || (numbered && g.known);
                return numbered && g.pages.length >= (g.known ? 2 : 3) && (g.known || g.loaded >= 2);
            });
            candidates.sort((a, b) => Number(!!b.known) - Number(!!a.known) || b.pages.length - a.pages.length);
            if (!candidates.length) return false;
            const pages = strip ? [strip] : candidates[0].pages;
            const path = new Set();
            for (const img of pages) {
                for (let el = img; el && !path.has(el); el = el.parentElement) path.add(el);
            }
            const style = document.createElement('style');
            const focus = '[' + marker + ']';
            const parent = strip ? focus + ':not(#images)' : focus;
            style.textContent = parent + ' > :not(' + focus + '), ' + focus + '::before, ' +
                focus + '::after {display:none!important}' +
                focus + ' {display:block!important;position:static!important;float:none!important;' +
                'width:100%!important;max-width:none!important;height:auto!important;max-height:none!important;' +
                'min-height:0!important;margin:0!important;padding:0!important;border:none!important;' +
                'background:#000!important;line-height:0!important;font-size:0!important;' +
                'overflow:visible!important;transform:none!important;scroll-behavior:auto!important}';
            const original = [scrollX, scrollY];
            const scroll = (left, top) => scrollTo({left, top, behavior:'instant'});
            const stripOffset = () => Math.max(0, -strip.getBoundingClientRect().top);
            let offset = strip ? stripOffset() : 0;
            function restore() {
                style.remove();
                for (const el of path) el.removeAttribute(marker);
            }
            function dispose() {
                restore();
                delete document[key];
                removeEventListener('pagehide', dispose);
                removeEventListener('hashchange', valid);
                removeEventListener('popstate', valid);
                window.navigation?.removeEventListener('currententrychange', valid);
            }
            function valid() {
                if (location.href === url && pages.every(img => img.isConnected)) return true;
                dispose();
                return false;
            }
            function run(action) {
                if (!valid()) return false;
                if (action === 'active') return true;
                if (action === 'close') {
                    if (strip && style.isConnected) offset = stripOffset();
                    dispose();
                    if (strip) scroll(0, scrollY + strip.getBoundingClientRect().top + offset);
                    else scroll(...original);
                    return true;
                }
                if (action === 'hide') {
                    if (!style.isConnected) return true;
                    offset = scrollY;
                    restore();
                    const comments = Array.from(document.querySelectorAll(
                        '#comments, #wpdcom, .wpdiscuz, #disqus_thread, .comments-area, #chapter-comments, ' +
                        '.chapter-comments, #comment-section, .comment-section, .comments-section, #respond'
                    )).find(visible) || Array.from(document.querySelectorAll('h1,h2,h3,h4,h5,h6,[role=heading]'))
                        .find(el => /^(?:chapter\s+)?comments?(?:\s*[:(]?\s*\d+\)?)?$/i.test(el.textContent.trim()) &&
                            visible(el));
                    if (comments) comments.scrollIntoView({block:'start', behavior:'instant'});
                    else scroll(...original);
                    return true;
                }
                if (style.isConnected) return true;
                if (blocked() || document.querySelector(focus) || !pages.every(visible)) return false;
                try {
                    document.head.append(style);
                    if (!style.sheet) throw Error();
                    for (const el of path) el.setAttribute(marker, '');
                    scroll(0, offset);
                    return true;
                } catch (_) {
                    restore();
                    return false;
                }
            }
            if (!run('show')) return false;
            document[key] = run;
            addEventListener('pagehide', dispose);
            addEventListener('hashchange', valid);
            addEventListener('popstate', valid);
            window.navigation?.addEventListener('currententrychange', valid);
            return true;
        }
    """
}
