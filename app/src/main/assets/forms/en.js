/*
 * Tells which English words are forms of one word: "stressed" and "stresses" are "stress", "went" is "go".
 *
 * A general stemmer goes too far for a reader: it takes "university" and "universe" for one word.
 * So only endings that make forms are removed, by the rules of the Snowball stemmer (steps 1 and 5),
 * and irregular forms are listed.
 */
(function () {
  'use strict';
  const IRREGULAR = `be am is are was were been being;have has had having;do does did done doing;go goes went gone;
arise arose arisen;awake awoke awoken;bear bore borne born;beat beaten;become became;begin began begun;bend bent;bet;bind bound;
bite bit bitten;bleed bled;blow blew blown;break broke broken;breed bred;bring brought;build built;burn burnt;buy bought;
catch caught;choose chose chosen;cling clung;come came;creep crept;deal dealt;die dying;dig dug;draw drew drawn;dream dreamt;
drink drank drunk;drive drove driven;dwell dwelt;eat ate eaten;fall fell fallen;feed fed;feel felt;fight fought;find found;
free freed freeing;flee fled;fling flung;fly flew flown;forbid forbade forbidden;forget forgot forgotten;forgive forgave forgiven;foresee foresaw foreseen;
forsake forsook forsaken;freeze froze frozen;get got gotten;give gave given;grind ground;grow grew grown;hang hung;hear heard;
hide hid hidden;hold held;keep kept;kneel knelt;know knew known;lay laid;lead led;lean leant;leap leapt;learn learnt;leave left;
lend lent;lie lay lain lying;light lit;lose lost;quiz quizzes quizzed;make made;mean meant;meet met;mistake mistook mistaken;overcome overcame;
overhear overheard;overtake overtook overtaken;pay paid;plead pled;prove proven;ride rode ridden;ring rang rung;rise rose risen;
run ran;say said;see saw seen;seek sought;sell sold;send sent;sew sewn;shake shook shaken;shine shone;shoot shot;show shown;
shrink shrank shrunk;sing sang sung;sink sank sunk;sit sat;sleep slept;slide slid;sling slung;slink slunk;smell smelt;sneak snuck;
sow sown;speak spoke spoken;speed sped;spell spelt;spend spent;spill spilt;spin spun;spit spat;spoil spoilt;spring sprang sprung;
stand stood;steal stole stolen;stick stuck;sting stung;stink stank stunk;strew strewn;stride strode stridden;strike struck stricken;
string strung;strive strove striven;swear swore sworn;sweep swept;swell swollen;swim swam swum;swing swung;take took taken;
teach taught;tear tore torn;tell told;think thought;throw threw thrown;tie tying;tread trod trodden;undergo undergoes underwent undergone;
understand understood;undertake undertook undertaken;undo undoes undid undone;wake woke woken;wear wore worn;weave wove woven;weep wept;
win won;wind wound;withdraw withdrew withdrawn;withhold withheld;withstand withstood;wring wrung;write wrote written;
man men;woman women;child children;foot feet;tooth teeth;goose geese;mouse mice;louse lice;ox oxen;person people;
knife knives;life lives;wife wives;half halves;leaf leaves;shelf shelves;self selves;thief thieves;wolf wolves;loaf loaves;calf calves;
elf elves;scarf scarves;hoof hooves;crisis crises;criterion criteria;phenomenon phenomena;analysis analyses;
good better best;bad worse worst;far farther further farthest furthest;little less least;many more most`;
  // They only look like forms of "even", "in", "new" and so on.
  const NOT_FORMS = new Set(('evening morning during nothing something anything everything ceiling inning outing herring ' +
    'earring wedding pudding string spring news series species always perhaps besides sometimes afterwards towards ' +
    'does naked wicked sacred hatred hundred kindred indeed exceed proceed succeed bias atlas canvas christmas').split(' '));

  const bases = new Map();
  for (const line of IRREGULAR.split(';')) {
    const [base, ...forms] = line.trim().split(' ');
    for (const form of forms) bases.set(form, [...(bases.get(form) || []), base]);
  }

  const VOWEL = /[aeiouy]/;
  /** Ends with a vowel between consonants, as "hop" does: then a final "e" belongs to the word. */
  const SHORT_END = /(?:[^aeiouy][aeiouy][^aeiouywx]|^[aeiouy][^aeiouy])$/;
  const isShort = (w) => SHORT_END.test(w) && !/[aeiouy][^aeiouy]+[aeiouy]/.test(w);

  function withoutEnding(w) {
    if (w.length < 3 || NOT_FORMS.has(w)) return w;
    if (/sses$/.test(w)) w = w.slice(0, -2);
    else if (/ie[sd]$/.test(w)) w = w.slice(0, w.length > 4 ? -2 : -1);
    else if (/[^s]s$/.test(w) && !/(?:us|is)$/.test(w) && VOWEL.test(w.slice(0, -2))) w = w.slice(0, -1);
    const m = /^(.*[aeiouy].*)(?:ed|ing)$/.exec(w);
    if (m && !/eed$/.test(w)) {
      w = m[1];
      if (/(?:at|bl|iz)$/.test(w)) w += 'e';
      else if (/(?:bb|dd|ff|gg|mm|nn|pp|rr|tt)$/.test(w) && w.length > 3) w = w.slice(0, -1);
      else if (isShort(w)) w += 'e';
    } else if (/[aeiouy][^aeiouy]+eed$/.test(w)) w = w.slice(0, -1);
    if (w.length > 2 && /[^aeiouy]y$/.test(w)) w = w.slice(0, -1) + 'i';
    // "horse" and "horsing" meet at "hors"; "hope" and "breathe" keep the "e" that tells them from "hop" and "breath".
    if (/[aeiouy].*[^e]e$/.test(w) && !/the$/.test(w)) {
      const rest = w.slice(0, -1);
      if (!SHORT_END.test(rest) || /[aeiouy][^aeiouy]+[aeiouy]/.test(rest)) w = rest;
    }
    return w;
  }

  /** The key of a word that is already in its dictionary form. */
  const base = (word) => withoutEnding(word);

  /** All keys a word may have: "left" is "left" and also "leave". */
  function keys(word) {
    const w = word.replace(/'s?$/, '');
    const all = [withoutEnding(w), ...(bases.get(w) || []).map(withoutEnding)];
    // "buses" is "bus", but "noses" is "nose".
    if (/[sz]es$/.test(w)) all.push(w.slice(0, -2));
    // "travelled" is "travel", but "called" is "call".
    if (/ll(?:ed|ing)$/.test(w)) all.push(w.replace(/l(?:ed|ing)$/, ''));
    // "breathing" is "breathe", but "birthing" is "birth".
    if (/th(?:ed|ing)$/.test(w)) all.push(w.replace(/(?:ed|ing)$/, 'e'));
    return all;
  }

  Object.defineProperty(window, '__readerForms', { value: { lang: 'en', base, keys }, configurable: true });
})();
