package androidx.media3.extractor;
public interface ExtractorInput extends androidx.media3.common.DataReader {
 default long getPosition(){return 0;}
 default long getLength(){return -1;}
 default void readFully(byte[] b,int offset,int length) throws java.io.IOException {
  while(length>0){int n=read(b,offset,length);if(n<=0||n>length)throw new java.io.EOFException();offset+=n;length-=n;}
 }
}
