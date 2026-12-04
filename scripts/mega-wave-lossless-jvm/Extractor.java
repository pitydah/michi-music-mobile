package androidx.media3.extractor;
public interface Extractor {
 int RESULT_CONTINUE=0,RESULT_SEEK=1,RESULT_END_OF_INPUT=-1;
 boolean sniff(ExtractorInput input);
 default java.util.List<Object> getSniffFailureDetails(){return java.util.List.of();}
 default Extractor getUnderlyingImplementation(){return this;}
 void init(ExtractorOutput output); int read(ExtractorInput input,PositionHolder position); void seek(long position,long timeUs); void release();
}
