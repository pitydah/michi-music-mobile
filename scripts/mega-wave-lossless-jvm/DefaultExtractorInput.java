package androidx.media3.extractor;
import androidx.media3.common.DataReader;
/** Host double of the pinned three-argument constructor, no peek logic needed by scanner. */
public final class DefaultExtractorInput implements ExtractorInput {
 private final DataReader reader; private long position; private final long length;
 public DefaultExtractorInput(DataReader reader,long position,long length){this.reader=reader;this.position=position;this.length=length;}
 @Override public long getPosition(){return position;}
 @Override public long getLength(){return length;}
 @Override public int read(byte[] b,int offset,int size){int n=reader.read(b,offset,size);if(n>0)position+=n;return n;}
}
