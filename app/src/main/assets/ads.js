// Hides advertising. The app asks for the names on the page and answers with those that belong to ads.
(() => {
  if (window.__ads) return;
  const known = new Set();
  let sheet = null;
  let isChanged = true;
  const root = document.documentElement;
  if (root) new MutationObserver(() => { isChanged = true; })
    .observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'id'] });

  const styles = () => {
    if (sheet) return sheet;
    try {
      // The rules of the page about styles do not touch these.
      sheet = new CSSStyleSheet();
      document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
    } catch (e) {
      const element = document.createElement('style');
      (document.head || document.documentElement).append(element);
      sheet = element.sheet;
    }
    return sheet;
  };

  window.__ads = {
    // Every selector is a rule of its own, so that one the page does not understand spoils nothing.
    hide(selectors) {
      const rules = styles();
      for (const selector of selectors) {
        try { rules.insertRule(`${selector}{display:none!important}`, rules.cssRules.length); } catch (e) { /* not for this version */ }
      }
    },
    // Classes and ids that were not there the last time.
    names() {
      if (!isChanged) return [];
      isChanged = false;
      const found = [];
      const add = (name) => { if (!known.has(name)) { known.add(name); found.push(name); } };
      for (const element of document.querySelectorAll('[class],[id]')) {
        // A field named "id" hides the property of its form.
        const id = element.getAttribute('id');
        if (id) add(`#${id}`);
        for (const name of element.classList) add(`.${name}`);
      }
      return found;
    },
  };
})();
