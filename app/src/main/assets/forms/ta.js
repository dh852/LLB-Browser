// Built by tools/build-forms.js. Snowball stemmers, BSD-3-Clause, see LICENSE-snowball.txt.
(function () {
'use strict';
// @ts-check

class BaseStemmer {
    constructor() {
        /** @protected */
        this.current = '';
        this.c = 0;
        this.limit = 0;
        this.limit_backward = 0;
        this.bra = 0;
        this.ket = 0;
        this.af = 0;
    }

    /**
     * @param {string} value
     */
    setCurrent(value) {
        this.current = value;
        this.c = 0;
        this.limit = this.current.length;
        this.limit_backward = 0;
        this.bra = this.c;
        this.ket = this.limit;
    }

    /**
     * @return {string}
     */
    getCurrent() {
        return this.current;
    }

    /**
     * @param {BaseStemmer} other
     */
    copy_from(other) {
        /** @protected */
        this.current          = other.current;
        this.c                = other.c;
        this.limit            = other.limit;
        this.limit_backward   = other.limit_backward;
        this.bra              = other.bra;
        this.ket              = other.ket;
    }

    /**
     * @param {Array<number>} s
     * @param {number} min
     * @param {number} max
     * @return {boolean}
     */
    in_grouping(s, min, max) {
        /** @protected */
        if (this.c >= this.limit) return false;
        let ch = this.current.charCodeAt(this.c);
        if (ch > max || ch < min) return false;
        ch -= min;
        if ((s[ch >>> 3] & (0x1 << (ch & 0x7))) === 0) return false;
        this.c++;
        return true;
    }

    /**
     * @param {Array<number>} s
     * @param {number} min
     * @param {number} max
     * @return {boolean}
     */
    go_in_grouping(s, min, max) {
        /** @protected */
        while (this.c < this.limit) {
            let ch = this.current.charCodeAt(this.c);
            if (ch > max || ch < min)
                return true;
            ch -= min;
            if ((s[ch >>> 3] & (0x1 << (ch & 0x7))) === 0)
                return true;
            this.c++;
        }
        return false;
    }

    /**
     * @param {Array<number>} s
     * @param {number} min
     * @param {number} max
     * @return {boolean}
     */
    in_grouping_b(s, min, max) {
        /** @protected */
        if (this.c <= this.limit_backward) return false;
        let ch = this.current.charCodeAt(this.c - 1);
        if (ch > max || ch < min) return false;
        ch -= min;
        if ((s[ch >>> 3] & (0x1 << (ch & 0x7))) === 0) return false;
        this.c--;
        return true;
    }

    /**
     * @param {Array<number>} s
     * @param {number} min
     * @param {number} max
     * @return {boolean}
     */
    go_in_grouping_b(s, min, max) {
        /** @protected */
        while (this.c > this.limit_backward) {
            let ch = this.current.charCodeAt(this.c - 1);
            if (ch > max || ch < min) return true;
            ch -= min;
            if ((s[ch >>> 3] & (0x1 << (ch & 0x7))) === 0) return true;
            this.c--;
        }
        return false;
    }

    /**
     * @param {Array<number>} s
     * @param {number} min
     * @param {number} max
     * @return {boolean}
     */
    out_grouping(s, min, max) {
        /** @protected */
        if (this.c >= this.limit) return false;
        let ch = this.current.charCodeAt(this.c);
        if (ch > max || ch < min) {
            this.c++;
            return true;
        }
        ch -= min;
        if ((s[ch >>> 3] & (0X1 << (ch & 0x7))) === 0) {
            this.c++;
            return true;
        }
        return false;
    }

    /**
     * @param {Array<number>} s
     * @param {number} min
     * @param {number} max
     * @return {boolean}
     */
    go_out_grouping(s, min, max) {
        /** @protected */
        while (this.c < this.limit) {
            let ch = this.current.charCodeAt(this.c);
            if (ch <= max && ch >= min) {
                ch -= min;
                if ((s[ch >>> 3] & (0X1 << (ch & 0x7))) !== 0) {
                    return true;
                }
            }
            this.c++;
        }
        return false;
    }

    /**
     * @param {Array<number>} s
     * @param {number} min
     * @param {number} max
     * @return {boolean}
     */
    out_grouping_b(s, min, max) {
        /** @protected */
        if (this.c <= this.limit_backward) return false;
        let ch = this.current.charCodeAt(this.c - 1);
        if (ch > max || ch < min) {
            this.c--;
            return true;
        }
        ch -= min;
        if ((s[ch >>> 3] & (0x1 << (ch & 0x7))) === 0) {
            this.c--;
            return true;
        }
        return false;
    }

    /**
     * @param {Array<number>} s
     * @param {number} min
     * @param {number} max
     * @return {boolean}
     */
    go_out_grouping_b(s, min, max) {
        /** @protected */
        while (this.c > this.limit_backward) {
            let ch = this.current.charCodeAt(this.c - 1);
            if (ch <= max && ch >= min) {
                ch -= min;
                if ((s[ch >>> 3] & (0x1 << (ch & 0x7))) !== 0) {
                    return true;
                }
            }
            this.c--;
        }
        return false;
    }

    /**
     * @param {string} s
     * @return {boolean}
     */
    eq_s(s) {
        /** @protected */
        if (this.limit - this.c < s.length) return false;
        if (!this.current.startsWith(s, this.c)) return false;
        this.c += s.length;
        return true;
    }

    /**
     * @param {string} s
     * @return {boolean}
     */
    eq_s_b(s) {
        /** @protected */
        if (this.c - this.limit_backward < s.length) return false;
        if (!this.current.endsWith(s, this.c)) return false;
        this.c -= s.length;
        return true;
    }

    /**
     * @param {Array<Array<string|number>>} v
     * @param {?function(): boolean} call_among_func
     * @return {number}
     */
    find_among(v, call_among_func) {
        /** @protected */
        let i = 0;
        let j = v.length;

        const c = this.c;
        const l = this.limit;

        let common_i = 0;
        let common_j = 0;

        let first_key_inspected = false;

        while (true) {
            const k = i + ((j - i) >>> 1);
            let diff = 0;
            let common = common_i < common_j ? common_i : common_j; // smaller
            // w[0]: string, w[1]: result, w[2]: substring_i (optional), w[3]: function (optional)
            const w = v[k];
            let i2;
            // @ts-expect-error: w[0] always string.
            for (i2 = common; i2 < w[0].length; i2++) {
                if (c + common === l) {
                    diff = -1;
                    break;
                }
                // @ts-expect-error: w[0] always string.
                diff = this.current.charCodeAt(c + common) - w[0].charCodeAt(i2);
                if (diff !== 0) break;
                common++;
            }
            if (diff < 0) {
                j = k;
                common_j = common;
            } else {
                i = k;
                common_i = common;
            }
            if (j - i <= 1) {
                if (i > 0) break; // v->s has been inspected
                if (j === i) break; // only one item in v

                // - but now we need to go round once more to get
                // v->s inspected. This looks messy, but is actually
                // the optimal approach.

                if (first_key_inspected) break;
                first_key_inspected = true;
            }
        }
        while (true) {
            const w = v[i];
            // @ts-expect-error: w[0] always string.
            if (common_i >= w[0].length) {
                // @ts-expect-error: w[0] always string.
                this.c = c + w[0].length;
                // @ts-expect-error: w[1] always number.
                if (w.length < 4) return w[1];
                // @ts-expect-error: w[3] always number.
                this.af = w[3];
                // @ts-expect-error: call_among_func never null here.
                if (call_among_func.call(this)) {
                    // @ts-expect-error: w[0] always string.
                    this.c = c + w[0].length;
                    // @ts-expect-error: w[3] always number.
                    return w[1];
                }
            }
            // Tests for undefined (if w.length < 2) or 0.
            if (!w[2]) return 0;
            // @ts-expect-error: w[2] always number.
            i -= w[2];
        }
    }

    // find_among_b is for backwards processing. Same comments apply
    /**
     * @param {Array<Array<string|number>>} v
     * @param {?function(): boolean} call_among_func
     */
    find_among_b(v, call_among_func) {
        /** @protected */
        let i = 0;
        let j = v.length

        const c = this.c;
        const lb = this.limit_backward;

        let common_i = 0;
        let common_j = 0;

        let first_key_inspected = false;

        while (true) {
            const k = i + ((j - i) >> 1);
            let diff = 0;
            let common = common_i < common_j ? common_i : common_j;
            const w = v[k];
            let i2;
            // @ts-expect-error: w[0] always string.
            for (i2 = w[0].length - 1 - common; i2 >= 0; i2--) {
                if (c - common === lb) {
                    diff = -1;
                    break;
                }
                // @ts-expect-error: w[0] always string.
                diff = this.current.charCodeAt(c - 1 - common) - w[0].charCodeAt(i2);
                if (diff !== 0) break;
                common++;
            }
            if (diff < 0) {
                j = k;
                common_j = common;
            } else {
                i = k;
                common_i = common;
            }
            if (j - i <= 1) {
                if (i > 0) break;
                if (j === i) break;
                if (first_key_inspected) break;
                first_key_inspected = true;
            }
        }
        while (true) {
            const w = v[i];
            // @ts-expect-error: w[0] always string.
            if (common_i >= w[0].length) {
                // @ts-expect-error: w[0] always string.
                this.c = c - w[0].length;
                if (w.length < 4) return w[1];
                // @ts-expect-error: w[3] always number.
                this.af = w[3];
                // @ts-expect-error: call_among_func never null here.
                if (call_among_func.call(this)) {
                    // @ts-expect-error: w[0] always string.
                    this.c = c - w[0].length;
                    return w[1];
                }
            }
            // Tests for undefined (if w.length < 2) or 0.
            if (!w[2]) return 0;
            // @ts-expect-error: w[2] always number.
            i -= w[2];
        }
    }

    /* to replace chars between c_bra and c_ket in this.current by the
     * chars in s.
     */
    /**
     * @param {number} c_bra
     * @param {number} c_ket
     * @param {string} s
     * @return {number}
     */
    #replace_s(c_bra, c_ket, s) {
        const adjustment = s.length - (c_ket - c_bra);
        this.current = this.current.slice(0, c_bra) + s + this.current.slice(c_ket);
        this.limit += adjustment;
        if (this.c >= c_ket) this.c += adjustment;
        else if (this.c > c_bra) this.c = c_bra;
        return adjustment;
    }

    /**
     */
    #slice_check() {
        console.assert(this.bra >= 0);
        console.assert(this.bra <= this.ket);
        console.assert(this.ket <= this.limit);
        console.assert(this.limit <= this.current.length);
    }

    /**
     * @param {string} s
     */
    slice_from(s) {
        /** @protected */
        this.#slice_check();
        this.#replace_s(this.bra, this.ket, s);
        this.ket = this.bra + s.length;
    }

    /**
     */
    slice_del() {
        /** @protected */
        this.slice_from("");
    }

    /**
     * @param {number} c_bra
     * @param {number} c_ket
     * @param {string} s
     */
    insert(c_bra, c_ket, s) {
        /** @protected */
        const adjustment = this.#replace_s(c_bra, c_ket, s);
        if (c_bra <= this.bra) this.bra += adjustment;
        if (c_bra <= this.ket) this.ket += adjustment;
    }

    /**
     * @return {string}
     */
    slice_to() {
        /** @protected */
        this.#slice_check();
        return this.current.slice(this.bra, this.ket);
    }
}

// Generated from tamil.sbl by Snowball 3.1.1 - https://snowballstem.org/

// deno-lint-ignore-file ban-unused-ignore no-constant-condition no-empty prefer-const

const a_0 = [
    ["\u0BB5\u0BC1", 3],
    ["\u0BB5\u0BC2", 4],
    ["\u0BB5\u0BCA", 2],
    ["\u0BB5\u0BCB", 1]
];

const /** Array<string> */ as_0 = ["\u0B93", "\u0B92", "\u0B89", "\u0B8A"];

const a_1 = [
    ["\u0B95", -1],
    ["\u0B99", -1],
    ["\u0B9A", -1],
    ["\u0B9E", -1],
    ["\u0BA4", -1],
    ["\u0BA8", -1],
    ["\u0BAA", -1],
    ["\u0BAE", -1],
    ["\u0BAF", -1],
    ["\u0BB5", -1]
];

const a_2 = [
    ["\u0BBF", -1],
    ["\u0BC0", -1],
    ["\u0BC8", -1]
];

const a_3 = [
    ["\u0BBE", -1],
    ["\u0BBF", -1],
    ["\u0BC0", -1],
    ["\u0BC1", -1],
    ["\u0BC2", -1],
    ["\u0BC6", -1],
    ["\u0BC7", -1],
    ["\u0BC8", -1]
];

const a_4 = [
    ["", 2],
    ["\u0BC8", 1, 1],
    ["\u0BCD", 1, 2]
];

const /** Array<string> */ as_4 = ["", "\u0BAE\u0BCD"];

const a_5 = [
    ["\u0BA8\u0BCD\u0BA4", 1],
    ["\u0BAF", 1],
    ["\u0BB5", 1],
    ["\u0BA9\u0BC1", 8],
    ["\u0BC1\u0B95\u0BCD", 7],
    ["\u0BC1\u0B95\u0BCD\u0B95\u0BCD", 7],
    ["\u0B9F\u0BCD\u0B95\u0BCD", 3],
    ["\u0BB1\u0BCD\u0B95\u0BCD", 4],
    ["\u0B99\u0BCD", 9],
    ["\u0B9F\u0BCD\u0B9F\u0BCD", 5],
    ["\u0BA4\u0BCD\u0BA4\u0BCD", 6],
    ["\u0BA8\u0BCD\u0BA4\u0BCD", 1],
    ["\u0BA8\u0BCD", 1],
    ["\u0B9F\u0BCD\u0BAA\u0BCD", 3],
    ["\u0BAF\u0BCD", 2],
    ["\u0BA9\u0BCD\u0BB1\u0BCD", 4],
    ["\u0BB5\u0BCD", 1]
];

const a_6 = [
    ["\u0B95", -1],
    ["\u0B9A", -1],
    ["\u0B9F", -1],
    ["\u0BA4", -1],
    ["\u0BAA", -1],
    ["\u0BB1", -1]
];

const a_7 = [
    ["\u0B95", -1],
    ["\u0B9A", -1],
    ["\u0B9F", -1],
    ["\u0BA4", -1],
    ["\u0BAA", -1],
    ["\u0BB1", -1]
];

const a_8 = [
    ["\u0B9E", -1],
    ["\u0BA3", -1],
    ["\u0BA8", -1],
    ["\u0BA9", -1],
    ["\u0BAE", -1],
    ["\u0BAF", -1],
    ["\u0BB0", -1],
    ["\u0BB2", -1],
    ["\u0BB3", -1],
    ["\u0BB4", -1],
    ["\u0BB5", -1]
];

const a_9 = [
    ["\u0BBE", -1],
    ["\u0BBF", -1],
    ["\u0BC0", -1],
    ["\u0BC1", -1],
    ["\u0BC2", -1],
    ["\u0BC6", -1],
    ["\u0BC7", -1],
    ["\u0BC8", -1],
    ["\u0BCD", -1]
];

const a_10 = [
    ["\u0B85", -1],
    ["\u0B87", -1],
    ["\u0B89", -1]
];

const a_11 = [
    ["\u0B95", -1],
    ["\u0B99", -1],
    ["\u0B9A", -1],
    ["\u0B9E", -1],
    ["\u0BA4", -1],
    ["\u0BA8", -1],
    ["\u0BAA", -1],
    ["\u0BAE", -1],
    ["\u0BAF", -1],
    ["\u0BB5", -1]
];

const a_12 = [
    ["\u0B95", -1],
    ["\u0B9A", -1],
    ["\u0B9F", -1],
    ["\u0BA4", -1],
    ["\u0BAA", -1],
    ["\u0BB1", -1]
];

const a_13 = [
    ["\u0B95\u0BB3\u0BCD", 4],
    ["\u0BC1\u0B99\u0BCD\u0B95\u0BB3\u0BCD", 1, 1],
    ["\u0B9F\u0BCD\u0B95\u0BB3\u0BCD", 3, 2],
    ["\u0BB1\u0BCD\u0B95\u0BB3\u0BCD", 2, 3]
];

const a_14 = [
    ["\u0BBE", -1],
    ["\u0BC7", -1],
    ["\u0BCB", -1]
];

const a_15 = [
    ["\u0BAA\u0BBF", -1],
    ["\u0BB5\u0BBF", -1]
];

const a_16 = [
    ["\u0BBE", -1],
    ["\u0BBF", -1],
    ["\u0BC0", -1],
    ["\u0BC1", -1],
    ["\u0BC2", -1],
    ["\u0BC6", -1],
    ["\u0BC7", -1],
    ["\u0BC8", -1]
];

const a_17 = [
    ["\u0BAA\u0B9F\u0BCD\u0B9F", 3],
    ["\u0BAA\u0B9F\u0BCD\u0B9F\u0BA3", 3],
    ["\u0BA4\u0BBE\u0BA9", 3],
    ["\u0BAA\u0B9F\u0BBF\u0BA4\u0BBE\u0BA9", 3, 1],
    ["\u0BC6\u0BA9", 1],
    ["\u0BBE\u0B95\u0BBF\u0BAF", 1],
    ["\u0B95\u0BC1\u0BB0\u0BBF\u0BAF", 3],
    ["\u0BC1\u0B9F\u0BC8\u0BAF", 1],
    ["\u0BB2\u0BCD\u0BB2", 2],
    ["\u0BC1\u0BB3\u0BCD\u0BB3", 1],
    ["\u0BBE\u0B95\u0BBF", 1],
    ["\u0BAA\u0B9F\u0BBF", 3],
    ["\u0BBF\u0BA9\u0BCD\u0BB1\u0BBF", 1],
    ["\u0BAA\u0BB1\u0BCD\u0BB1\u0BBF", 3],
    ["\u0BAA\u0B9F\u0BC1", 3],
    ["\u0BB5\u0BBF\u0B9F\u0BC1", 3],
    ["\u0BAA\u0B9F\u0BCD\u0B9F\u0BC1", 3],
    ["\u0BB5\u0BBF\u0B9F\u0BCD\u0B9F\u0BC1", 3],
    ["\u0BAA\u0B9F\u0BCD\u0B9F\u0BA4\u0BC1", 3],
    ["\u0BC6\u0BA9\u0BCD\u0BB1\u0BC1", 1],
    ["\u0BC1\u0B9F\u0BC8", 1],
    ["\u0BBF\u0BB2\u0BCD\u0BB2\u0BC8", 1],
    ["\u0BC1\u0B9F\u0BA9\u0BCD", 1],
    ["\u0BBF\u0B9F\u0BAE\u0BCD", 1],
    ["\u0BC6\u0BB2\u0BCD\u0BB2\u0BBE\u0BAE\u0BCD", 3],
    ["\u0BC6\u0BA9\u0BC1\u0BAE\u0BCD", 1]
];

const a_18 = [
    ["\u0BBE", -1],
    ["\u0BBF", -1],
    ["\u0BC0", -1],
    ["\u0BC1", -1],
    ["\u0BC2", -1],
    ["\u0BC6", -1],
    ["\u0BC7", -1],
    ["\u0BC8", -1]
];

const a_19 = [
    ["\u0BBE", -1],
    ["\u0BBF", -1],
    ["\u0BC0", -1],
    ["\u0BC1", -1],
    ["\u0BC2", -1],
    ["\u0BC6", -1],
    ["\u0BC7", -1],
    ["\u0BC8", -1]
];

const a_20 = [
    ["\u0BB5\u0BBF\u0B9F", 2],
    ["\u0BC0", 7],
    ["\u0BCA\u0B9F\u0BC1", 2],
    ["\u0BCB\u0B9F\u0BC1", 2],
    ["\u0BA4\u0BC1", 6],
    ["\u0BBF\u0BB0\u0BC1\u0BA8\u0BCD\u0BA4\u0BC1", 2, 1],
    ["\u0BBF\u0BA9\u0BCD\u0BB1\u0BC1", 2],
    ["\u0BC1\u0B9F\u0BC8", 2],
    ["\u0BA9\u0BC8", 1],
    ["\u0B95\u0BA3\u0BCD", 1],
    ["\u0BBF\u0BA9\u0BCD", 3],
    ["\u0BAE\u0BC1\u0BA9\u0BCD", 1],
    ["\u0BBF\u0B9F\u0BAE\u0BCD", 4],
    ["\u0BBF\u0BB1\u0BCD", 2],
    ["\u0BAE\u0BC7\u0BB1\u0BCD", 1],
    ["\u0BB2\u0BCD", 5],
    ["\u0BBE\u0BAE\u0BB2\u0BCD", 2, 1],
    ["\u0BBE\u0BB2\u0BCD", 2, 2],
    ["\u0BBF\u0BB2\u0BCD", 2, 3],
    ["\u0BAE\u0BC7\u0BB2\u0BCD", 1, 4],
    ["\u0BC1\u0BB3\u0BCD", 2],
    ["\u0B95\u0BC0\u0BB4\u0BCD", 1]
];

const a_21 = [
    ["\u0B95", -1],
    ["\u0B9A", -1],
    ["\u0B9F", -1],
    ["\u0BA4", -1],
    ["\u0BAA", -1],
    ["\u0BB1", -1]
];

const a_22 = [
    ["\u0B95", -1],
    ["\u0B9A", -1],
    ["\u0B9F", -1],
    ["\u0BA4", -1],
    ["\u0BAA", -1],
    ["\u0BB1", -1]
];

const a_23 = [
    ["\u0B85", -1],
    ["\u0B86", -1],
    ["\u0B87", -1],
    ["\u0B88", -1],
    ["\u0B89", -1],
    ["\u0B8A", -1],
    ["\u0B8E", -1],
    ["\u0B8F", -1],
    ["\u0B90", -1],
    ["\u0B92", -1],
    ["\u0B93", -1],
    ["\u0B94", -1]
];

const a_24 = [
    ["\u0BBE", -1],
    ["\u0BBF", -1],
    ["\u0BC0", -1],
    ["\u0BC1", -1],
    ["\u0BC2", -1],
    ["\u0BC6", -1],
    ["\u0BC7", -1],
    ["\u0BC8", -1]
];

const a_25 = [
    ["\u0B95", 1],
    ["\u0BA4", 1],
    ["\u0BA9", 1],
    ["\u0BAA", 1],
    ["\u0BAF", 1],
    ["\u0BBE", 5],
    ["\u0B95\u0BC1", 6],
    ["\u0BAA\u0B9F\u0BC1", 1],
    ["\u0BA4\u0BC1", 3],
    ["\u0BBF\u0BB1\u0BCD\u0BB1\u0BC1", 1],
    ["\u0BA9\u0BC8", 1],
    ["\u0BB5\u0BC8", 1],
    ["\u0BA9\u0BA9\u0BCD", 1],
    ["\u0BAA\u0BA9\u0BCD", 1],
    ["\u0BB5\u0BA9\u0BCD", 2],
    ["\u0BBE\u0BA9\u0BCD", 4],
    ["\u0BA9\u0BBE\u0BA9\u0BCD", 1, 1],
    ["\u0BAE\u0BBF\u0BA9\u0BCD", 1],
    ["\u0BA9\u0BC6\u0BA9\u0BCD", 1],
    ["\u0BC7\u0BA9\u0BCD", 5],
    ["\u0BA9\u0BAE\u0BCD", 1],
    ["\u0BAA\u0BAE\u0BCD", 1],
    ["\u0BBE\u0BAE\u0BCD", 5],
    ["\u0B95\u0BC1\u0BAE\u0BCD", 1],
    ["\u0B9F\u0BC1\u0BAE\u0BCD", 5],
    ["\u0BA4\u0BC1\u0BAE\u0BCD", 1],
    ["\u0BB1\u0BC1\u0BAE\u0BCD", 1],
    ["\u0BC6\u0BAE\u0BCD", 5],
    ["\u0BC7\u0BAE\u0BCD", 5],
    ["\u0BCB\u0BAE\u0BCD", 5],
    ["\u0BBE\u0BAF\u0BCD", 5],
    ["\u0BA9\u0BB0\u0BCD", 1],
    ["\u0BAA\u0BB0\u0BCD", 1],
    ["\u0BC0\u0BAF\u0BB0\u0BCD", 5],
    ["\u0BB5\u0BB0\u0BCD", 1],
    ["\u0BBE\u0BB0\u0BCD", 5],
    ["\u0BA9\u0BBE\u0BB0\u0BCD", 1, 1],
    ["\u0BAE\u0BBE\u0BB0\u0BCD", 1, 2],
    ["\u0B95\u0BCA\u0BA3\u0BCD\u0B9F\u0BBF\u0BB0\u0BCD", 1],
    ["\u0BA9\u0BBF\u0BB0\u0BCD", 5],
    ["\u0BC0\u0BB0\u0BCD", 5],
    ["\u0BA9\u0BB3\u0BCD", 1],
    ["\u0BAA\u0BB3\u0BCD", 1],
    ["\u0BB5\u0BB3\u0BCD", 1],
    ["\u0BBE\u0BB3\u0BCD", 5],
    ["\u0BA9\u0BBE\u0BB3\u0BCD", 1, 1]
];

const a_26 = [
    ["\u0B95\u0BBF\u0BB1", -1],
    ["\u0B95\u0BBF\u0BA9\u0BCD\u0BB1", -1],
    ["\u0BBE\u0BA8\u0BBF\u0BA9\u0BCD\u0BB1", -1],
    ["\u0B95\u0BBF\u0BB1\u0BCD", -1],
    ["\u0B95\u0BBF\u0BA9\u0BCD\u0BB1\u0BCD", -1],
    ["\u0BBE\u0BA8\u0BBF\u0BA9\u0BCD\u0BB1\u0BCD", -1]
];



class Stemmer extends BaseStemmer {

    #B_found_vetrumai_urupu/** boolean */ = false;


    /** @return {boolean} */
    #r_has_min_length() {
        return this.current.length > 4;
    }

    /** @return {boolean} */
    #r_fix_va_start() {
        let /** number */ a;
        this.bra = this.c;
        a = this.find_among(a_0);
        if (a === 0) return false;
        this.ket = this.c;
        this.slice_from(as_0[a - 1]);
        return true;
    }

    /** @return {boolean} */
    #r_fix_endings() {
        const /** number */ v_1 = this.c;
        // deno-lint-ignore no-unused-labels
        lab0: {
            while (true) {
                const /** number */ v_2 = this.c;
                // deno-lint-ignore no-unused-labels
                lab1: {
                    if (!this.#r_fix_ending()) break lab1;
                    continue;
                }
                this.c = v_2;
                break;
            }
        }
        this.c = v_1;
        return true;
    }

    /** @return {boolean} */
    #r_remove_question_prefixes() {
        this.bra = this.c;
        if (!(this.eq_s("\u0B8E"))) return false;
        if (this.find_among(a_1) === 0) return false;
        if (!(this.eq_s("\u0BCD"))) return false;
        this.ket = this.c;
        this.slice_del();
        const /** number */ v_1 = this.c;
        this.#r_fix_va_start();
        this.c = v_1;
        return true;
    }

    /** @return {boolean} */
    #r_fix_ending() {
        let /** number */ a;
        if (this.current.length <= 3) return false;
        this.limit_backward = this.c; this.c = this.limit;
        // deno-lint-ignore no-unused-labels
        lab0: {
            const /** number */ v_1 = this.limit - this.c;
            // deno-lint-ignore no-unused-labels
            lab1: {
                this.ket = this.c;
                a = this.find_among_b(a_5);
                if (a === 0) break lab1;
                this.bra = this.c;
                switch (a) {
                    case 1: {
                        this.slice_del();
                        break;
                    }
                    case 2: {
                        const /** number */ v_2 = this.limit - this.c;
                        if (this.find_among_b(a_2) === 0) break lab1;
                        this.c = this.limit - v_2;
                        this.slice_del();
                        break;
                    }
                    case 3: {
                        this.slice_from("\u0BB3\u0BCD");
                        break;
                    }
                    case 4: {
                        this.slice_from("\u0BB2\u0BCD");
                        break;
                    }
                    case 5: {
                        this.slice_from("\u0B9F\u0BC1");
                        break;
                    }
                    case 6: {
                        if (!this.#B_found_vetrumai_urupu) break lab1;
                        // deno-lint-ignore no-unused-labels
                        lab2: {
                            if (!(this.eq_s_b("\u0BC8"))) break lab2;
                            break lab1;
                        }
                        this.slice_from("\u0BAE\u0BCD");
                        break;
                    }
                    case 7: {
                        this.slice_from("\u0BCD");
                        break;
                    }
                    case 8: {
                        {
                            const /** number */ v_3 = this.limit - this.c;
                            // deno-lint-ignore no-unused-labels
                            lab3: {
                                if (this.find_among_b(a_3) === 0) break lab3;
                                break lab1;
                            }
                            this.c = this.limit - v_3;
                        }
                        this.slice_del();
                        break;
                    }
                    case 9: {
                        a = this.find_among_b(a_4);
                        this.slice_from(as_4[a - 1]);
                        break;
                    }
                }
                break lab0;
            }
            this.c = this.limit - v_1;
            this.ket = this.c;
            if (!(this.eq_s_b("\u0BCD"))) return false;
            // deno-lint-ignore no-unused-labels
            lab4: {
                const /** number */ v_4 = this.limit - this.c;
                // deno-lint-ignore no-unused-labels
                lab5: {
                    if (this.find_among_b(a_6) === 0) break lab5;
                    const /** number */ v_5 = this.limit - this.c;
                    // deno-lint-ignore no-unused-labels
                    lab6: {
                        if (!(this.eq_s_b("\u0BCD"))) {
                            this.c = this.limit - v_5;
                            break lab6;
                        }
                        if (this.find_among_b(a_7) === 0) {
                            this.c = this.limit - v_5;
                            break lab6;
                        }
                    }
                    this.bra = this.c;
                    this.slice_del();
                    break lab4;
                }
                this.c = this.limit - v_4;
                // deno-lint-ignore no-unused-labels
                lab7: {
                    if (this.find_among_b(a_8) === 0) break lab7;
                    this.bra = this.c;
                    if (!(this.eq_s_b("\u0BCD"))) break lab7;
                    this.slice_del();
                    break lab4;
                }
                this.c = this.limit - v_4;
                const /** number */ v_6 = this.limit - this.c;
                if (this.find_among_b(a_9) === 0) return false;
                this.c = this.limit - v_6;
                this.bra = this.c;
                this.slice_del();
            }
        }
        this.c = this.limit_backward;
        return true;
    }

    /** @return {boolean} */
    #r_remove_pronoun_prefixes() {
        this.bra = this.c;
        if (this.find_among(a_10) === 0) return false;
        if (this.find_among(a_11) === 0) return false;
        if (!(this.eq_s("\u0BCD"))) return false;
        this.ket = this.c;
        this.slice_del();
        const /** number */ v_1 = this.c;
        this.#r_fix_va_start();
        this.c = v_1;
        return true;
    }

    /** @return {boolean} */
    #r_remove_plural_suffix() {
        let /** number */ a;
        this.limit_backward = this.c; this.c = this.limit;
        this.ket = this.c;
        a = this.find_among_b(a_13);
        if (a === 0) return false;
        this.bra = this.c;
        switch (a) {
            case 1: {
                // deno-lint-ignore no-unused-labels
                lab0: {
                    const /** number */ v_1 = this.limit - this.c;
                    // deno-lint-ignore no-unused-labels
                    lab1: {
                        if (this.find_among_b(a_12) === 0) break lab1;
                        this.slice_from("\u0BC1\u0B99\u0BCD");
                        break lab0;
                    }
                    this.c = this.limit - v_1;
                    this.slice_from("\u0BCD");
                }
                break;
            }
            case 2: {
                this.slice_from("\u0BB2\u0BCD");
                break;
            }
            case 3: {
                this.slice_from("\u0BB3\u0BCD");
                break;
            }
            case 4: {
                this.slice_del();
                break;
            }
        }
        this.c = this.limit_backward;
        return true;
    }

    /** @return {boolean} */
    #r_remove_question_suffixes() {
        if (!this.#r_has_min_length()) return false;
        this.limit_backward = this.c; this.c = this.limit;
        const /** number */ v_1 = this.limit - this.c;
        // deno-lint-ignore no-unused-labels
        lab0: {
            this.ket = this.c;
            if (this.find_among_b(a_14) === 0) break lab0;
            this.bra = this.c;
            this.slice_from("\u0BCD");
        }
        this.c = this.limit - v_1;
        this.c = this.limit_backward;
        this.#r_fix_endings();
        return true;
    }

    /** @return {boolean} */
    #r_remove_command_suffixes() {
        if (!this.#r_has_min_length()) return false;
        this.limit_backward = this.c; this.c = this.limit;
        this.ket = this.c;
        if (this.find_among_b(a_15) === 0) return false;
        this.bra = this.c;
        this.slice_del();
        this.c = this.limit_backward;
        return true;
    }

    /** @return {boolean} */
    #r_remove_um() {
        if (!this.#r_has_min_length()) return false;
        this.limit_backward = this.c; this.c = this.limit;
        this.ket = this.c;
        if (!(this.eq_s_b("\u0BC1\u0BAE\u0BCD"))) return false;
        this.bra = this.c;
        this.slice_from("\u0BCD");
        this.c = this.limit_backward;
        const /** number */ v_1 = this.c;
        this.#r_fix_ending();
        this.c = v_1;
        return true;
    }

    /** @return {boolean} */
    #r_remove_common_word_endings() {
        let /** number */ a;
        if (!this.#r_has_min_length()) return false;
        this.limit_backward = this.c; this.c = this.limit;
        this.ket = this.c;
        a = this.find_among_b(a_17);
        if (a === 0) return false;
        this.bra = this.c;
        switch (a) {
            case 1: {
                this.slice_from("\u0BCD");
                break;
            }
            case 2: {
                {
                    const /** number */ v_1 = this.limit - this.c;
                    // deno-lint-ignore no-unused-labels
                    lab0: {
                        if (this.find_among_b(a_16) === 0) break lab0;
                        return false;
                    }
                    this.c = this.limit - v_1;
                }
                this.slice_from("\u0BCD");
                break;
            }
            case 3: {
                this.slice_del();
                break;
            }
        }
        this.c = this.limit_backward;
        this.#r_fix_endings();
        return true;
    }

    /** @return {boolean} */
    #r_remove_vetrumai_urupukal() {
        let /** number */ a;
        this.#B_found_vetrumai_urupu = false;
        if (!this.#r_has_min_length()) return false;
        this.limit_backward = this.c; this.c = this.limit;
        // deno-lint-ignore no-unused-labels
        lab0: {
            const /** number */ v_1 = this.limit - this.c;
            // deno-lint-ignore no-unused-labels
            lab1: {
                const /** number */ v_2 = this.limit - this.c;
                this.ket = this.c;
                a = this.find_among_b(a_20);
                if (a === 0) break lab1;
                this.bra = this.c;
                switch (a) {
                    case 1: {
                        this.slice_del();
                        break;
                    }
                    case 2: {
                        this.slice_from("\u0BCD");
                        break;
                    }
                    case 3: {
                        // deno-lint-ignore no-unused-labels
                        lab2: {
                            if (!(this.eq_s_b("\u0BAE"))) break lab2;
                            break lab1;
                        }
                        this.slice_from("\u0BCD");
                        break;
                    }
                    case 4: {
                        if (this.current.length < 7) break lab1;
                        this.slice_from("\u0BCD");
                        break;
                    }
                    case 5: {
                        {
                            const /** number */ v_3 = this.limit - this.c;
                            // deno-lint-ignore no-unused-labels
                            lab3: {
                                if (this.find_among_b(a_18) === 0) break lab3;
                                break lab1;
                            }
                            this.c = this.limit - v_3;
                        }
                        this.slice_from("\u0BCD");
                        break;
                    }
                    case 6: {
                        {
                            const /** number */ v_4 = this.limit - this.c;
                            // deno-lint-ignore no-unused-labels
                            lab4: {
                                if (this.find_among_b(a_19) === 0) break lab4;
                                break lab1;
                            }
                            this.c = this.limit - v_4;
                        }
                        this.slice_del();
                        break;
                    }
                    case 7: {
                        this.slice_from("\u0BBF");
                        break;
                    }
                }
                this.c = this.limit - v_2;
                break lab0;
            }
            this.c = this.limit - v_1;
            const /** number */ v_5 = this.limit - this.c;
            this.ket = this.c;
            if (!(this.eq_s_b("\u0BC8"))) return false;
            // deno-lint-ignore no-unused-labels
            lab5: {
                const /** number */ v_6 = this.limit - this.c;
                // deno-lint-ignore no-unused-labels
                lab6: {
                    {
                        const /** number */ v_7 = this.limit - this.c;
                        // deno-lint-ignore no-unused-labels
                        lab7: {
                            if (this.find_among_b(a_21) === 0) break lab7;
                            break lab6;
                        }
                        this.c = this.limit - v_7;
                    }
                    break lab5;
                }
                this.c = this.limit - v_6;
                const /** number */ v_8 = this.limit - this.c;
                if (this.find_among_b(a_22) === 0) return false;
                if (!(this.eq_s_b("\u0BCD"))) return false;
                this.c = this.limit - v_8;
            }
            this.bra = this.c;
            this.slice_from("\u0BCD");
            this.c = this.limit - v_5;
        }
        this.#B_found_vetrumai_urupu = true;
        const /** number */ v_9 = this.limit - this.c;
        // deno-lint-ignore no-unused-labels
        lab8: {
            this.ket = this.c;
            if (!(this.eq_s_b("\u0BBF\u0BA9\u0BCD"))) break lab8;
            this.bra = this.c;
            this.slice_from("\u0BCD");
        }
        this.c = this.limit - v_9;
        this.c = this.limit_backward;
        this.#r_fix_endings();
        return true;
    }

    /** @return {boolean} */
    #r_remove_tense_suffixes() {
        while (true) {
            const /** number */ v_1 = this.c;
            // deno-lint-ignore no-unused-labels
            lab0: {
                if (!this.#r_remove_tense_suffix()) break lab0;
                continue;
            }
            this.c = v_1;
            break;
        }
        return true;
    }

    /** @return {boolean} */
    #r_remove_tense_suffix() {
        let /** number */ a;
        let /** boolean */ B_found_a_match;
        B_found_a_match = false;
        if (!this.#r_has_min_length()) return false;
        this.limit_backward = this.c; this.c = this.limit;
        const /** number */ v_1 = this.limit - this.c;
        // deno-lint-ignore no-unused-labels
        lab0: {
            const /** number */ v_2 = this.limit - this.c;
            this.ket = this.c;
            a = this.find_among_b(a_25);
            if (a === 0) break lab0;
            this.bra = this.c;
            switch (a) {
                case 1: {
                    this.slice_del();
                    break;
                }
                case 2: {
                    {
                        const /** number */ v_3 = this.limit - this.c;
                        // deno-lint-ignore no-unused-labels
                        lab1: {
                            if (this.find_among_b(a_23) === 0) break lab1;
                            break lab0;
                        }
                        this.c = this.limit - v_3;
                    }
                    this.slice_del();
                    break;
                }
                case 3: {
                    {
                        const /** number */ v_4 = this.limit - this.c;
                        // deno-lint-ignore no-unused-labels
                        lab2: {
                            if (this.find_among_b(a_24) === 0) break lab2;
                            break lab0;
                        }
                        this.c = this.limit - v_4;
                    }
                    this.slice_del();
                    break;
                }
                case 4: {
                    // deno-lint-ignore no-unused-labels
                    lab3: {
                        if (!(this.eq_s_b("\u0B9A"))) break lab3;
                        break lab0;
                    }
                    this.slice_from("\u0BCD");
                    break;
                }
                case 5: {
                    this.slice_from("\u0BCD");
                    break;
                }
                case 6: {
                    const /** number */ v_5 = this.limit - this.c;
                    if (!(this.eq_s_b("\u0BCD"))) break lab0;
                    this.c = this.limit - v_5;
                    this.slice_del();
                    break;
                }
            }
            B_found_a_match = true;
            this.c = this.limit - v_2;
        }
        this.c = this.limit - v_1;
        const /** number */ v_6 = this.limit - this.c;
        // deno-lint-ignore no-unused-labels
        lab4: {
            this.ket = this.c;
            if (this.find_among_b(a_26) === 0) break lab4;
            this.bra = this.c;
            this.slice_del();
            B_found_a_match = true;
        }
        this.c = this.limit - v_6;
        this.c = this.limit_backward;
        this.#r_fix_endings();
        return B_found_a_match;
    }

    /** @return {boolean} */
    #stem() {
        this.#B_found_vetrumai_urupu = false;
        const /** number */ v_1 = this.c;
        this.#r_fix_ending();
        this.c = v_1;
        if (!this.#r_has_min_length()) return false;
        const /** number */ v_2 = this.c;
        this.#r_remove_question_prefixes();
        this.c = v_2;
        const /** number */ v_3 = this.c;
        this.#r_remove_pronoun_prefixes();
        this.c = v_3;
        this.#r_remove_question_suffixes();
        const /** number */ v_4 = this.c;
        this.#r_remove_um();
        this.c = v_4;
        const /** number */ v_5 = this.c;
        this.#r_remove_common_word_endings();
        this.c = v_5;
        const /** number */ v_6 = this.c;
        this.#r_remove_vetrumai_urupukal();
        this.c = v_6;
        const /** number */ v_7 = this.c;
        this.#r_remove_plural_suffix();
        this.c = v_7;
        const /** number */ v_8 = this.c;
        this.#r_remove_command_suffixes();
        this.c = v_8;
        const /** number */ v_9 = this.c;
        this.#r_remove_tense_suffixes();
        this.c = v_9;
        return true;
    }

    /**@return{string}*/
    stem(/**string*/input) {
        this.setCurrent(input);
        this.#stem();
        return this.getCurrent();
    }

    stemWord = this.stem;
}


const stemmer = new Stemmer();
const base = (word) => stemmer.stemWord(word);
Object.defineProperty(window, '__readerForms', {
  value: { lang: 'ta', base, keys: (word) => [base(word)] }, configurable: true,
});
})();
