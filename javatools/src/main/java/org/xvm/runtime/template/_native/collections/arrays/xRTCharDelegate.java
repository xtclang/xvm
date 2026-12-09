package org.xvm.runtime.template._native.collections.arrays;

import java.util.Arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xBoolean;
import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template.numbers.xInt64;

import org.xvm.runtime.template.text.xChar;

/**
 * Native {@code RTDelegate<Char>} implementation.
 */
public class xRTCharDelegate
        extends xRTDelegate {
    public static xRTCharDelegate INSTANCE;

    public xRTCharDelegate(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
    }

    @Override
    public TypeConstant getCanonicalType() {
        ConstantPool pool = pool();
        return pool.ensureParameterizedTypeConstant(
                getInceptionClassConstant().getType(),
                pool.typeChar());
    }

    @Override
    public DelegateHandle createDelegate(Container container, TypeConstant typeElement, int cCapacity,
                                         ObjectHandle[] ahContent, Mutability mutability) {
        int[] an    = new int[cCapacity];
        int   cSize = ahContent.length;

        for (int i = 0; i < cSize; i++) {
            an[i] = (int) ((JavaLong) ahContent[i]).getValue();
        }
        return new CharArrayHandle(getCanonicalClass(), an, cSize, mutability);
    }

    // ----- RTDelegate API ------------------------------------------------------------------------

    @Override
    public int invokePreInc(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        if (checkWriteInPlace(frame, hDelegate, lIndex, hDelegate.m_cSize) == Op.R_EXCEPTION) {
            return Op.R_EXCEPTION;
        }

        // we post increment to get the old value and check the range
        int chValue = hDelegate.m_anValue[(int) lIndex]++;
        if (chValue == Character.MAX_CODE_POINT ||
                chValue == Character.MIN_SURROGATE - 1) {
            --hDelegate.m_anValue[(int) lIndex];
            return overflow(frame);
        }
        return frame.assignValue(iReturn, xChar.makeHandle(chValue + 1));
    }

    @Override
    public int invokePreDec(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        if (checkWriteInPlace(frame, hDelegate, lIndex, hDelegate.m_cSize) == Op.R_EXCEPTION) {
            return Op.R_EXCEPTION;
        }

        // we post decrement to get the old value and check the range
        int chValue = hDelegate.m_anValue[(int) lIndex]--;
        if (chValue == Character.MIN_CODE_POINT ||
                chValue == Character.MAX_SURROGATE + 1) {
            ++hDelegate.m_anValue[(int) lIndex];
            return overflow(frame);
        }
        return frame.assignValue(iReturn, xChar.makeHandle(chValue - 1));
    }

    @Override
    public int invokePostInc(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        if (checkWriteInPlace(frame, hDelegate, lIndex, hDelegate.m_cSize) == Op.R_EXCEPTION) {
            return Op.R_EXCEPTION;
        }

        int chValue = hDelegate.m_anValue[(int) lIndex]++;
        if (chValue == Character.MAX_CODE_POINT ||
                chValue == Character.MIN_SURROGATE - 1) {
            --hDelegate.m_anValue[(int) lIndex];
            return overflow(frame);
        }
        return frame.assignValue(iReturn, xChar.makeHandle(chValue));
    }

    @Override
    public int invokePostDec(Frame frame, ObjectHandle hTarget, long lIndex, int iReturn) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        if (checkWriteInPlace(frame, hDelegate, lIndex, hDelegate.m_cSize) == Op.R_EXCEPTION) {
            return Op.R_EXCEPTION;
        }

        int chValue = hDelegate.m_anValue[(int) lIndex]--;
        if (chValue == Character.MIN_CODE_POINT ||
                chValue == Character.MAX_SURROGATE + 1) {
            ++hDelegate.m_anValue[(int) lIndex];
            return overflow(frame);
        }
        return frame.assignValue(iReturn, xChar.makeHandle(chValue));
    }

    @Override
    public DelegateHandle fill(DelegateHandle hTarget, int cSize, ObjectHandle hValue) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        Arrays.fill(hDelegate.m_anValue, 0, cSize, (int) ((JavaLong) hValue).getValue());
        hDelegate.m_cSize = cSize;
        return hDelegate;
    }

    @Override
    public int getPropertyCapacity(Frame frame, ObjectHandle hTarget, int iReturn) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        return frame.assignValue(iReturn, xInt64.makeHandle(hDelegate.m_anValue.length));
    }

    @Override
    public int setPropertyCapacity(Frame frame, ObjectHandle hTarget, long nCapacity) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        int[] anOld = hDelegate.m_anValue;
        int   nSize = (int) hDelegate.m_cSize;

        if (nCapacity < nSize) {
            return frame.raiseException(
                xException.illegalArgument(frame, "Capacity cannot be less then size"));
        }

        // for now, no trimming
        int nCapacityOld = anOld.length;
        if (nCapacity > nCapacityOld) {
            int[] anNew = new int[(int) nCapacity];
            System.arraycopy(anOld, 0, anNew, 0, anOld.length);
            hDelegate.m_anValue = anNew;
        }
        return Op.R_NEXT;
    }

    @Override
    public int callEquals(Frame frame, TypeComposition clazz,
                          ObjectHandle hValue1, ObjectHandle hValue2, int iReturn) {
        CharArrayHandle h1 = (CharArrayHandle) hValue1;
        CharArrayHandle h2 = (CharArrayHandle) hValue2;

        return frame.assignValue(iReturn,
                xBoolean.makeHandle(Arrays.equals(h1.m_anValue, h2.m_anValue)));
    }

    @Override
    public boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2) {
        if (!(hValue1 instanceof CharArrayHandle h1) || !(hValue2 instanceof CharArrayHandle h2)) {
            return false;
        }

        if (h1 == h2) {
            return true;
        }

        return h1.getMutability() == h2.getMutability()
            && h1.m_cSize == h2.m_cSize
            && Arrays.equals(h1.m_anValue, h2.m_anValue);
    }

    @Override
    protected DelegateHandle createCopyImpl(DelegateHandle hTarget, Mutability mutability,
                                            long ofStart, long cSize, boolean fReverse) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        int[] anValue = Arrays.copyOfRange(
                hDelegate.m_anValue, (int) ofStart, (int) (ofStart + cSize));
        if (fReverse) {
            anValue = reverse(anValue, (int) cSize);
        }

        return new CharArrayHandle(hDelegate.getComposition(), anValue, (int) cSize, mutability);
    }

    @Override
    protected int extractArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex, int iReturn) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        return frame.assignValue(iReturn, xChar.makeHandle(hDelegate.m_anValue[(int) lIndex]));
    }

    @Override
    protected int assignArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex,
                                       ObjectHandle hValue) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;

        int   cSize   = (int) hDelegate.m_cSize;
        int[] anValue = hDelegate.m_anValue;
        int   nIndex  = (int) lIndex;

        if (nIndex >= cSize) {
            if (nIndex >= anValue.length) {
                anValue = hDelegate.m_anValue = grow(anValue, nIndex + 1);
            }

            hDelegate.m_cSize = nIndex + 1;
        }

        anValue[nIndex] = (int) ((JavaLong) hValue).getValue();
        return Op.R_NEXT;
    }

    @Override
    protected void insertElementImpl(DelegateHandle hTarget, ObjectHandle hElement, long lIndex) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;
        int             cSize     = (int) hDelegate.m_cSize;
        int[]           anValue   = hDelegate.m_anValue;

        if (cSize == anValue.length) {
            anValue = hDelegate.m_anValue = grow(hDelegate.m_anValue, cSize + 1);
        }
        hDelegate.m_cSize++;

        if (lIndex == cSize) {
            anValue[cSize] = (int) ((JavaLong) hElement).getValue();
        } else {
            // insert
            int nIndex = (int) lIndex;
            System.arraycopy(anValue, nIndex, anValue, nIndex + 1, cSize - nIndex);
            anValue[nIndex] = (int) ((JavaLong) hElement).getValue();
        }
    }

    @Override
    protected void deleteElementImpl(DelegateHandle hTarget, long lIndex) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;
        int             cSize     = (int) hDelegate.m_cSize;
        int[]           anValue   = hDelegate.m_anValue;
        int             nIndex    = (int) lIndex;

        if (nIndex < cSize - 1) {
            System.arraycopy(anValue, nIndex + 1, anValue, nIndex, cSize - nIndex - 1);
        }
        anValue[(int) --hDelegate.m_cSize] = 0;
    }

    @Override
    protected void deleteRangeImpl(DelegateHandle hTarget, long lIndex, long cDelete) {
        CharArrayHandle hDelegate = (CharArrayHandle) hTarget;
        int             cSize     = (int) hDelegate.m_cSize;
        int[]           anValue   = hDelegate.m_anValue;
        int             nIndex    = (int) lIndex;
        int             nDelete   = (int) cDelete;

        if (nIndex < cSize - nDelete) {
            System.arraycopy(anValue, nIndex + nDelete, anValue, nIndex, cSize - nIndex - nDelete);
        }
        hDelegate.m_cSize -= cDelete;
    }

    @Override
    public int invokeIndexOfElement(Frame frame, DelegateHandle hTarget, ObjectHandle hValue,
                                    long ofFrom, int[] aiReturn) {
        CharArrayHandle hChars = getSearchSource(hTarget);
        if (hChars == null) {
            return Op.R_FALLBACK;
        }

        int chValue = (int) ((JavaLong) hValue).getValue();
        int nStep   = hTarget.step();
        int of      = indexOfChar(hChars.m_anValue, hTarget.firstIndex(), nStep,
                        (int) hTarget.m_cSize, chValue, ofFrom);
        return assignIndex(frame, of, aiReturn);
    }

    @Override
    public int invokeIndexOf(Frame frame, DelegateHandle hTarget, DelegateHandle hNeedle,
                             long ofFrom, int[] aiReturn) {
        CharArrayHandle hChars = getSearchSource(hTarget);
        CharArrayHandle hMatch = getSearchSource(hNeedle);
        if (hChars == null || hMatch == null) {
            return Op.R_FALLBACK;
        }

        int cch      = (int) hTarget.m_cSize;
        int cchMatch = (int) hNeedle.m_cSize;

        ofFrom = Math.max(ofFrom, 0);
        if (ofFrom > cch - cchMatch) {
            return frame.assignValue(aiReturn[0], xBoolean.FALSE);
        }
        if (cchMatch == 0) {
            return frame.assignValues(aiReturn, xBoolean.TRUE, xInt64.makeHandle(ofFrom));
        }

        int[] an       = hChars.m_anValue;
        int[] anMatch  = hMatch.m_anValue;
        int   nStep    = hTarget.step();
        int   nMatch   = hNeedle.step();
        int   ofFirst  = hTarget.firstIndex();
        int   ofNeedle = hNeedle.firstIndex();

        if (cchMatch == 1) {
            return assignIndex(frame, indexOfChar(an, ofFirst, nStep, cch, anMatch[ofNeedle], ofFrom),
                    aiReturn);
        }

        int of = cchMatch <= MAX_SHORT_NEEDLE_LENGTH
                ? indexOfShort(an, ofFirst, nStep, cch, anMatch, ofNeedle, nMatch, cchMatch, (int) ofFrom)
                : indexOfLong(an, ofFirst, nStep, cch, anMatch, ofNeedle, nMatch, cchMatch, (int) ofFrom);
        return assignIndex(frame, of, aiReturn);
    }

    // ----- helper methods ------------------------------------------------------------------------

    private static int[] reverse(int[] anValue, int cSize) {
        int[] anValueR = new int[cSize];
        for (int i = 0; i < cSize; i++) {
            anValueR[i] = anValue[cSize - 1 - i];
        }
        return anValueR;
    }

    private int[] grow(int[] anValue, int cSize) {
        int cCapacity = calculateCapacity(anValue.length, cSize);

        int[] anNew = new int[cCapacity];
        System.arraycopy(anValue, 0, anNew, 0, anValue.length);
        return anNew;
    }

    /**
     * Resolve a fully readable range backed by character storage in this delegate.
     *
     * @return the backing handle, or {@code null} to use the List implementation
     */
    private CharArrayHandle getSearchSource(DelegateHandle hTarget) {
        return getReadableSource(hTarget) instanceof CharArrayHandle hChars
                && hChars.getTemplate() == this
                ? hChars
                : null;
    }

    /**
     * Scan the range in logical order for a single code point.
     *
     * @return the first matching logical index, or {@code -1} if the code point is absent
     */
    private static int indexOfChar(int[] an, int ofFirst, int nStep, int cch, int chValue, long ofFrom) {
        int of = Math.clamp(ofFrom, 0, cch);
        for (int ofChar = ofFirst + of * nStep; of < cch; ++of, ofChar += nStep) {
            if (an[ofChar] == chValue) {
                return of;
            }
        }
        return -1;
    }

    /**
     * Search for a short sequence, with independent directions for the target and the needle.
     *
     * @return the first matching logical index, or {@code -1} if the sequence is absent
     */
    private static int indexOfShort(int[] an, int ofFirst, int nStep, int cch,
                                    int[] anMatch, int ofNeedle, int nMatch, int cchMatch, int ofFrom) {
        // for short needles, check both ends before comparing the interior
        int nLast   = cchMatch - 1;
        int chFirst = anMatch[ofNeedle];
        int chLast  = anMatch[ofNeedle + nLast * nMatch];

        Next:
        for (int of = ofFrom, ofEnd = cch - nLast; of < ofEnd; ++of) {
            int ofChar = ofFirst + of * nStep;
            if (an[ofChar + nLast * nStep] == chLast && an[ofChar] == chFirst) {
                for (int i = 1; i < nLast; ++i) {
                    if (an[ofChar + i * nStep] != anMatch[ofNeedle + i * nMatch]) {
                        continue Next;
                    }
                }
                return of;
            }
        }
        return -1;
    }

    /**
     * Search for a longer sequence in linear time using Knuth-Morris-Pratt.
     *
     * @return the first matching logical index, or {@code -1} if the sequence is absent
     */
    private static int indexOfLong(int[] an, int ofFirst, int nStep, int cch,
                                   int[] anMatch, int ofNeedle, int nMatch, int cchMatch, int ofFrom) {
        // Knuth-Morris-Pratt keeps repeated prefixes from making the search quadratic
        int[] anPrefix = new int[cchMatch];
        for (int i = 1, cMatch = 0; i < cchMatch; ++i) {
            cMatch = matchPrefix(anMatch, ofNeedle, nMatch, anPrefix, cMatch,
                    anMatch[ofNeedle + i * nMatch]);
            anPrefix[i] = cMatch;
        }

        for (int of = ofFrom, cMatch = 0; of < cch; ++of) {
            cMatch = matchPrefix(anMatch, ofNeedle, nMatch, anPrefix, cMatch,
                    an[ofFirst + of * nStep]);
            if (cMatch == cchMatch) {
                return of + 1 - cMatch;
            }
        }
        return -1;
    }

    /**
     * Extend the current prefix match by one code point, using the prefix table on a mismatch.
     *
     * @return the length of the matched prefix after consuming the code point
     */
    private static int matchPrefix(int[] an, int of, int nStep, int[] anPrefix, int cMatch, int ch) {
        while (cMatch > 0 && ch != an[of + cMatch * nStep]) {
            cMatch = anPrefix[cMatch - 1];
        }
        return ch == an[of + cMatch * nStep] ? cMatch + 1 : cMatch;
    }

    public static int[] getChars(CharArrayHandle hChars, int ofStart, int cChars, boolean fReverse) {
        int[] an = hChars.m_anValue;

        if (hChars.getMutability() == Mutability.Constant &&
                ofStart == 0 && cChars == an.length && !fReverse) {
            return an;
        }

        an = Arrays.copyOfRange(an, ofStart, ofStart + cChars);
        return fReverse ? reverse(an, cChars) : an;
    }

    // ----- DelegateHandle ------------------------------------------------------------------------

    public static class CharArrayHandle
            extends DelegateHandle {
        protected int[] m_anValue;

        protected CharArrayHandle(TypeComposition clazz, int[] anValue,
                                  int cSize, Mutability mutability) {
            super(clazz, mutability);

            m_anValue = anValue;
            m_cSize   = cSize;
        }

        @Override
        public boolean makeImmutable() {
            if (isMutable()) {
                purgeUnusedSpace();
            }
            return super.makeImmutable();
        }

        protected void purgeUnusedSpace() {
            int[] an = m_anValue;
            int   c  = (int) m_cSize;
            if (an.length != c) {
                int[] anNew = new int[c];
                System.arraycopy(an, 0, anNew, 0, c);
                m_anValue = anNew;
            }
        }

        @Override
        public boolean checkAssign(ObjectHandle hValue) {
            return hValue.getTemplate() == xChar.INSTANCE;
        }

        @Override
        public int compareTo(ObjectHandle that) {
            int[] anThis = m_anValue;
            int   cThis  = (int) m_cSize;
            int[] anThat = ((CharArrayHandle) that).m_anValue;
            int   cThat  = (int) ((CharArrayHandle) that).m_cSize;

            if (cThis != cThat) {
                return cThis - cThat;
            }

            for (int i = 0; i < cThis; i++) {
                int iDiff = anThis[i] - anThat[i];
                if (iDiff != 0) {
                    return iDiff;
                }
            }
            return 0;
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(m_anValue);
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof CharArrayHandle
                && Arrays.equals(m_anValue, ((CharArrayHandle) obj).m_anValue);
        }

        @Override
        public String toString() {
            // for debugging only
            return new String(m_anValue, 0, (int) m_cSize);
        }
    }

    public CharArrayHandle makeHandle(int[] an, Mutability mutability) {
        return new CharArrayHandle(getCanonicalClass(), an, an.length, mutability);
    }
}
