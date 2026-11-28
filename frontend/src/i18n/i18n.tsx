import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import type { MessageKey } from './messages';
import { loadLanguage, translate, translateLoose, translateServer, type Lang, type Vars } from './translate';

interface I18n {
  lang: Lang;
  setLang(l: Lang): void;
  /** A catalogue string (checked at compile time). */
  t(key: MessageKey, vars?: Vars): string;
  /** Text that may be a catalogue string (enum codes, labels sent by the API); unknown text is shown as-is. */
  tl(text: string, vars?: Vars): string;
  /** An English message from the API (business rules, errors). */
  ts(message: string): string;
}

const Ctx = createContext<I18n>({ lang: 'en', setLang: () => {}, t: (k, v) => translate('en', k, v), tl: (s, v) => translateLoose('en', s, v), ts: (m) => m });

export function I18nProvider({ children }: { children: ReactNode }) {
  const [lang, setLangState] = useState<Lang>(() => { try { return (localStorage.getItem('millos.lang') as Lang) || 'en'; } catch { return 'en'; } });
  const [loaded, setLoaded] = useState(0); // bumps when a language chunk arrives, so the page re-renders translated
  useEffect(() => {
    document.documentElement.lang = lang;
    let live = true;
    loadLanguage(lang).then(() => { if (live) setLoaded((n) => n + 1); }).catch(() => { /* stays English */ });
    return () => { live = false; };
  }, [lang]);
  const value = useMemo<I18n>(() => ({
    lang,
    setLang: (l) => { try { localStorage.setItem('millos.lang', l); } catch { /* ignore */ } setLangState(l); },
    t: (k, v) => translate(lang, k, v),
    tl: (s, v) => translateLoose(lang, s, v),
    ts: (m) => translateServer(lang, m),
  }), [lang, loaded]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
export const useI18n = () => useContext(Ctx);
