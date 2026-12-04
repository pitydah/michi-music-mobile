package androidx.media3.extractor;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.util.ParsableByteArray;
public interface TrackOutput {
 int SAMPLE_DATA_PART_MAIN=0; class CryptoData {}
 void durationUs(long durationUs); void format(Format format);
 int sampleData(DataReader input,int length,boolean allowEndOfInput,int sampleDataPart);
 void sampleData(ParsableByteArray data,int length,int sampleDataPart);
 default void sampleData(ParsableByteArray data,int length){sampleData(data,length,0);}
 void sampleMetadata(long timeUs,int flags,int size,int offset,CryptoData cryptoData);
}
