package org.xvm.runtime.template._native.collections.arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.ClassTemplate;
import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.JavaLong;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.collections.xArray.Mutability;

import org.xvm.runtime.template.numbers.xInt64;

import org.xvm.runtime.template._native.collections.arrays.BitBasedDelegate.BitArrayHandle;
import org.xvm.runtime.template._native.collections.arrays.ByteBasedDelegate.ByteArrayHandle;
import org.xvm.runtime.template._native.collections.arrays.LongBasedDelegate.LongArrayHandle;

/**
 * The abstract base of RTView* implementations.
 */
public abstract class xRTView
        extends xRTDelegate {
    protected xRTView(Container container, ClassStructure structure) {
        super(container, structure, false);
    }

    @Override
    public ClassTemplate getTemplate(TypeConstant type) {
        return this;
    }

    // ----- RTDelegate API ------------------------------------------------------------------------

    @Override
    protected int getPropertyCapacity(Frame frame, ObjectHandle hTarget, int iReturn) {
        return hTarget instanceof PackedViewHandle hView && hView.getMutability() == Mutability.Mutable
                ? frame.assignValue(iReturn, xInt64.makeHandle(hView.getCapacity()))
                : getPropertySize(frame, hTarget, iReturn);
    }

    @Override
    protected int setPropertyCapacity(Frame frame, ObjectHandle hTarget, long nCapacity) {
        DelegateHandle hView = (DelegateHandle) hTarget;

        if (hView instanceof PackedViewHandle hPacked && hView.getMutability() == Mutability.Mutable) {
            return nCapacity >= hView.getSize() && hPacked.ensureCapacity(nCapacity, false)
                    ? Op.R_NEXT
                    : frame.raiseException(xException.illegalArgument(frame, "Invalid capacity: " + nCapacity));
        }
        return nCapacity == hView.getSize()
            ? Op.R_NEXT
            : frame.raiseException(xException.readOnly(frame, hView.getMutability()));
    }

    @Override
    protected int invokeInsertElement(Frame frame, ObjectHandle hTarget,
                                      JavaLong hIndex, ObjectHandle hValue, int iReturn) {
        if (hTarget instanceof PackedViewHandle hView && hView.getMutability() == Mutability.Mutable) {
            if (!hView.checkAssign(hValue)) {
                return frame.raiseException(
                        xException.typeMismatch(frame, hValue.getType(), hView.getElementType()));
            }

            long index = hIndex.getValue();
            long cSize = hView.getSize();
            if (index < 0 || index > cSize || !hView.insertGap(index, 1)) {
                return frame.raiseException(xException.outOfBounds(frame, index, cSize));
            }

            int iResult = assignArrayValueImpl(frame, hView, index, hValue);
            return iResult == Op.R_NEXT ? frame.assignValue(iReturn, hView) : iResult;
        }
        return frame.raiseException(
                xException.readOnly(frame, ((DelegateHandle) hTarget).getMutability()));
    }

    @Override
    protected int invokeDeleteElement(Frame frame, ObjectHandle hTarget, ObjectHandle hValue, int iReturn) {
        if (hTarget instanceof PackedViewHandle hView && hView.getMutability() == Mutability.Mutable) {
            long index = ((JavaLong) hValue).getValue();
            if (index < 0 || index >= hView.getSize()) {
                return frame.raiseException(xException.outOfBounds(frame, index, hView.getSize()));
            }
            if (deleteRange(hView, index, 1) == null) {
                return frame.raiseException(xException.readOnly(frame, "Read-only view"));
            }
            return frame.assignValue(iReturn, hView);
        }
        return frame.raiseException(
                xException.readOnly(frame, ((DelegateHandle) hTarget).getMutability()));
    }

    @Override
    public DelegateHandle fill(DelegateHandle hTarget, int cSize, ObjectHandle hValue) {
        return null;
    }

    @Override
    public DelegateHandle deleteRange(DelegateHandle hTarget, long ofStart, long cSize) {
        if (hTarget instanceof PackedViewHandle hView && hView.getMutability() == Mutability.Mutable
                && hView.f_hSource.getMutability() == Mutability.Mutable) {
            DelegateHandle hSource  = hView.f_hSource;
            xRTDelegate    template = (xRTDelegate) hSource.getTemplate();
            int            cGroup   = hView.f_cElements;

            if (template.deleteRange(hSource, ofStart * cGroup, cSize * cGroup) == hSource) {
                return hView;
            }
        }
        return null;
    }

    // ----- handle --------------------------------------------------------------------------------

    /**
     * The abstract base of view handles.
     */
    protected abstract static class ViewHandle
            extends DelegateHandle {
        protected ViewHandle(TypeComposition clazz, Mutability mutability) {
            super(clazz, mutability);
        }

        public abstract DelegateHandle getSource();

        /**
         * @return the underlying (fully unwrapped) delegate handle
         */
        public DelegateHandle unwrapSource() {
            DelegateHandle hSource = getSource();
            return hSource instanceof ViewHandle hView
                    ? hView.unwrapSource()
                    : hSource;
        }
    }

    /**
     * A view that groups a fixed number of source elements into each view element.
     */
    protected static class PackedViewHandle
            extends ViewHandle {
        public final DelegateHandle f_hSource;
        private final int           f_cElements;

        protected PackedViewHandle(TypeComposition clazz, DelegateHandle hSource,
                                   int cElements, Mutability mutability) {
            super(clazz, mutability);

            f_hSource   = hSource;
            f_cElements = cElements;
        }

        @Override
        public long getSize() {
            return f_hSource.getSize() / f_cElements;
        }

        @Override
        public boolean clear() {
            if (f_hSource.getMutability() != Mutability.Mutable) {
                return false;
            }
            if (getSize() * f_cElements == f_hSource.getSize()) {
                return f_hSource.clear();
            }

            // a sibling view may have left an incomplete group at the end
            return ((xRTView) getTemplate()).deleteRange(this, 0, getSize()) != null;
        }

        @Override
        public DelegateHandle getSource() {
            return f_hSource;
        }

        /**
         * Copy a range of bytes for a reified byte or signed byte view.
         */
        protected byte[] copyBytes(long ofStart, long cBytes, boolean fReverse, Mutability mutability) {
            ByteView view = (ByteView) f_hSource.getTemplate();
            byte[]   ab   = view.getBytes(f_hSource, ofStart, cBytes, fReverse);

            // getBytes may return the original storage of a constant array
            if (mutability != Mutability.Constant && unwrapSource() instanceof ByteArrayHandle hBytes
                    && ab == hBytes.m_abValue) {
                return ab.clone();
            }
            return ab;
        }

        /**
         * @return the number of whole view elements that fit in the backing storage
         */
        private long getCapacity() {
            long cSource = switch (f_hSource) {
                case BitArrayHandle   hBits  -> (long) hBits.m_abValue.length * 8;
                case ByteArrayHandle  hBytes -> hBytes.m_abValue.length;
                case LongArrayHandle  hLongs -> (long) hLongs.m_alValue.length
                        * ((LongBasedDelegate) hLongs.getTemplate()).f_nValuesPerLong;
                case PackedViewHandle hView  -> hView.getCapacity();
                default                      -> f_hSource.getSize();
            };
            return cSource / f_cElements;
        }

        /**
         * Open a gap in the backing array, preserving any partial group at the end.
         */
        private boolean insertGap(long index, int cInsert) {
            if (f_hSource.getMutability() != Mutability.Mutable
                    || cInsert > Integer.MAX_VALUE / f_cElements) {
                return false;
            }

            long ofStart = index * f_cElements;
            int  cShift  = cInsert * f_cElements;
            if (f_hSource instanceof PackedViewHandle hView) {
                return hView.insertGap(ofStart, cShift);
            }

            long cSize = f_hSource.getSize();
            if (cSize + cShift > Integer.MAX_VALUE) {
                return false;
            }

            switch (f_hSource) {
            case BitArrayHandle hBits -> {
                byte[] ab = hBits.ensureSize(cSize + cShift);
                for (long i = cSize - 1; i >= ofStart; --i) {
                    BitBasedDelegate.setBit(ab, i + cShift, BitBasedDelegate.getBit(ab, i));
                }
            }
            case ByteArrayHandle hBytes -> {
                byte[] ab = hBytes.ensureSize(cSize + cShift);
                int of = (int) ofStart;
                System.arraycopy(ab, of, ab, of + cShift, (int) cSize - of);
            }
            case LongArrayHandle hLongs -> {
                LongBasedDelegate template = (LongBasedDelegate) hLongs.getTemplate();
                long[] al = hLongs.ensureSize(cSize + cShift);
                for (long i = cSize - 1; i >= ofStart; --i) {
                    template.setValue(al, i + cShift, template.getValue(al, i));
                }
            }
            default -> {
                return false;
            }
            }
            return true;
        }

        /**
         * Grow the backing array before a write beyond the end of the view.
         *
         * @return true iff the view can accommodate the requested size
         */
        protected boolean ensureSize(long cSize) {
            return cSize > 0 && ensureCapacity(cSize, true);
        }

        /**
         * Reserve storage and optionally extend the logical size of the underlying array.
         */
        private boolean ensureCapacity(long cSize, boolean fExtend) {
            if (getMutability() != Mutability.Mutable || f_hSource.getMutability() != Mutability.Mutable
                    || cSize > Integer.MAX_VALUE / f_cElements) {
                return false;
            }

            long cSource = cSize * f_cElements;
            switch (f_hSource) {
            case PackedViewHandle hView -> {
                return hView.ensureCapacity(cSource, fExtend);
            }
            case ByteArrayHandle hBytes -> hBytes.ensureCapacity(cSource);
            case LongArrayHandle hLongs -> hLongs.ensureCapacity(cSource);
            default -> {
                return false;
            }
            }

            if (fExtend) {
                f_hSource.m_cSize = cSource;
            }
            return true;
        }
    }

    /**
     * A view's identity is the identity of the delegate it projects.
     */
    @Override
    public boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2) {
        if (hValue1 == hValue2) {
            return true;
        }

        if (!(hValue1 instanceof ViewHandle h1) || !(hValue2 instanceof ViewHandle h2)) {
            return false;
        }

        DelegateHandle hSource1 = h1.getSource();
        DelegateHandle hSource2 = h2.getSource();

        return h1.getMutability() == h2.getMutability()
            && h1.getSize()       == h2.getSize()
            && hSource1.getTemplate() == hSource2.getTemplate()
            && hSource1.getTemplate().compareIdentity(hSource1, hSource2);
    }
}
