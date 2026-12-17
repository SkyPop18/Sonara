function readSpotifyList(path) {
    if (location.origin !== "https://open.spotify.com") return null;
    const main = document.querySelector("main");
    const library = path === "/collection/playlists";
    const current = location.pathname.replace(/^\/intl-[^/]+/, "").replace(/\/$/, "");
    const signedIn = document.querySelector('[data-testid="user-widget-link"], [data-testid="user-widget-avatar"], [data-testid="user-widget-avatar-container"], a[href="/collection/tracks"], [id*="spotify:collection:tracks"]');
    if (!signedIn && document.querySelector('[data-testid="login-button"]')) return {signedOut: true};
    if (!main || !signedIn) return null;
    if (!library && current !== path) return null;

    const selector = 'a[href*="/playlist/"], [id^="listrow-title-spotify:playlist:"], [data-uri^="spotify:playlist:"]';
    const inCollection = library && current === path && main.querySelector(selector);
    const scope = library && !inCollection
        ? document.querySelector('[data-testid="your-library-container"], [data-testid="playlist-list"]') ||
            document.querySelector('nav, [role="navigation"]')
        : main;
    if (!scope) return null;
    const rows = [];
    let first;
    if (library) {
        for (const link of scope.querySelectorAll(selector)) {
            const id = link.matches("a")
                ? link.origin === location.origin && link.pathname.match(/^\/(?:intl-[^/]+\/)?playlist\/([a-zA-Z0-9]{22})\/?$/)
                : (link.dataset.uri || link.id).match(/spotify:playlist:([a-zA-Z0-9]{22})$/);
            if (!id) continue;
            const card = link.closest('[role="listitem"], [data-encore-id="listRow"], [data-testid="card-container"], li');
            const name = link.innerText.trim() || card?.querySelector('[data-encore-id="listRowTitle"], [data-encore-id="cardTitle"], p')?.innerText.trim()
                || link.getAttribute("aria-label") || link.title;
            if (!name) continue;
            first ??= link;
            rows.push(["/playlist/" + id[1], name.split("\n")[0]]);
        }
    } else {
        for (const row of main.querySelectorAll('[data-testid="tracklist-row"]')) {
            const title = row.querySelector('[data-testid="internal-track-link"], a[href*="/track/"]')?.innerText.trim()
                || row.querySelector('[aria-colindex="2"]')?.innerText.trim().split("\n")[0];
            const artist = row.querySelector('a[href*="/artist/"]')?.innerText.trim();
            if (!title || !artist) continue;
            first ??= row;
            const position = row.closest("[aria-rowindex]")?.getAttribute("aria-rowindex");
            rows.push([position || JSON.stringify([title, artist]), title, artist]);
        }
    }
    let scroll = first || scope;
    while (scroll && !(scroll.scrollHeight > scroll.clientHeight && scroll.clientHeight > 0 &&
        /auto|scroll/.test(getComputedStyle(scroll).overflowY))) scroll = scroll.parentElement;
    const end = !scroll || scroll.scrollTop + scroll.clientHeight >= scroll.scrollHeight - 2;
    if (!end) scroll.scrollTop += Math.max(1, Math.floor(scroll.clientHeight * 0.7));
    const empty = !!scope.querySelector('[data-testid*="empty"], a[href="/collection/tracks"], [id*="spotify:collection:tracks"]')
        || !!main.querySelector('[data-testid*="empty"]');
    return {rows, end, empty};
}
