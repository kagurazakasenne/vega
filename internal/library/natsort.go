package library

import (
	"strings"
	"unicode"
)

// naturalLess compares strings so that embedded numbers sort numerically:
// "第2集" < "第10集", "Season 2" < "Season 10".
func naturalLess(a, b string) bool {
	ia, ib := 0, 0
	la, lb := len(a), len(b)
	for ia < la && ib < lb {
		ca, cb := rune(a[ia]), rune(b[ib])
		if isDigit(ca) && isDigit(cb) {
			sa, sb := ia, ib
			for ia < la && isDigit(rune(a[ia])) {
				ia++
			}
			for ib < lb && isDigit(rune(b[ib])) {
				ib++
			}
			na := strings.TrimLeft(a[sa:ia], "0")
			nb := strings.TrimLeft(b[sb:ib], "0")
			if len(na) != len(nb) {
				return len(na) < len(nb)
			}
			if na != nb {
				return na < nb
			}
			continue
		}
		ra, rb := unicode.ToLower(ca), unicode.ToLower(cb)
		if ra != rb {
			return ra < rb
		}
		ia++
		ib++
	}
	return la-ia < lb-ib
}

func isDigit(r rune) bool { return r >= '0' && r <= '9' }

func naturalSort(names []string) {
	// insertion sort: folder lists are small and this keeps the dependency list short
	for i := 1; i < len(names); i++ {
		for j := i; j > 0 && naturalLess(names[j], names[j-1]); j-- {
			names[j], names[j-1] = names[j-1], names[j]
		}
	}
}
