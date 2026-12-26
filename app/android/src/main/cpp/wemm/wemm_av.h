// Adapted for Local Second Brain (v0.4.0) from Tencent/WeMM-Embedding, commit c7653cf65fa0243748d5e0b9ab18eabcf64a0f12,
// runtime/native_media, Apache License 2.0 (https://github.com/Tencent/WeMM-Embedding/blob/main/LICENSE).
// Changes: the FFmpeg program calls are left out (the app decodes with Android's own decoders and passes PCM samples
// and RGB frames in), and the parts that read llama.cpp's internal picture types use a small stand-in.
#pragma once
#include "ggml.h"
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "gguf.h"
#include "nlohmann/json.hpp"
#include "torch_u8_resize.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <complex>
#include <cstring>
#include <fstream>
#include <limits>
#include <memory>
#include <numeric>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace wemm_video {
inline int round_even(double value) {
    const double low=std::floor(value), fraction=value-low;
    return int(low)+(fraction>0.5 || (fraction==0.5 && int(low)%2));
}

inline clip_image_size target_size(int width, int height, int maximum, int minimum=4096, int factor=32) {
    if (width<1 || height<1 || std::max(width,height)/double(std::min(width,height))>200)
        throw std::runtime_error("Video dimensions exceed the HF resize domain");
    int w=std::max(factor,round_even(width/double(factor))*factor);
    int h=std::max(factor,round_even(height/double(factor))*factor);
    if (int64_t(w)*h>maximum) {
        const double beta=std::sqrt(double(width)*height/maximum);
        w=int(std::floor(width/beta/factor))*factor;
        h=int(std::floor(height/beta/factor))*factor;
    } else if (int64_t(w)*h<minimum) {
        const double beta=std::sqrt(double(minimum)/(double(width)*height));
        w=int(std::ceil(width*beta/factor))*factor;
        h=int(std::ceil(height*beta/factor))*factor;
    }
    if (w<factor || h<factor) throw std::runtime_error("HF resize produced an invalid patch grid");
    return {w,h};
}

} // namespace wemm_video

#include "gguf.h"
#include "nlohmann/json.hpp"
#include <cmath>
#include <stdexcept>
#include <string>

namespace wemm_audio {
struct audio_protocol {
    int window_frames=0,stride_frames=0,windows=0,mel_bins=0;
    double seconds_per_token=0;
};

inline audio_protocol protocol_from_config(const nlohmann::ordered_json & config) {
    if((config.at("num_mel_bins")!=128 && config.at("num_mel_bins")!=80) || config.at("max_source_positions")!=1500 ||
       config.at("qformer_config").at("query_length")!=1)
        throw std::runtime_error("Unsupported Whisper30/QFormer input protocol");
    const double window=config.at("second_per_window"),stride=config.at("second_stride");
    if(!std::isfinite(window) || !std::isfinite(stride) || window<=0 || stride<=0 || window>30 || stride>30)
        throw std::runtime_error("Invalid checkpoint audio window/stride");
    audio_protocol p;
    p.mel_bins=config.at("num_mel_bins").get<int>();
    // Match round(1500 * seconds / 30) in this checkpoint's Whisper encoder.
    p.window_frames=int(std::nearbyint(1500*window/30));
    p.stride_frames=int(std::nearbyint(1500*stride/30));
    if(p.window_frames<1 || p.window_frames>1500 || p.stride_frames<1)
        throw std::runtime_error("Invalid native QFormer frame window");
    p.windows=(1500-p.window_frames)/p.stride_frames+1;
    p.seconds_per_token=stride;
    return p;
}

inline audio_protocol read_audio_protocol(const std::string & path) {
    auto * file=gguf_init_from_file(path.c_str(),{true,nullptr});
    if(!file) throw std::runtime_error("Cannot read checkpoint audio GGUF metadata");
    const auto key=gguf_find_key(file,"wemm.audio.config");
    if(key<0) {gguf_free(file);throw std::runtime_error("Missing checkpoint audio configuration");}
    const std::string text=gguf_get_val_str(file,key);gguf_free(file);
    return protocol_from_config(nlohmann::ordered_json::parse(text));
}
}

namespace wemm_audio {
using json = nlohmann::ordered_json;
constexpr int sample_rate = 16000, segment_samples = 480000;
constexpr int mel_frames = 3000, fft_size = 400, hop = 160;

inline void need(bool ok, const std::string & message) {
    if (!ok) throw std::runtime_error(message);
}

inline void write_floats(const std::string & path, const std::vector<float> & values) {
    std::ofstream out(path, std::ios::binary);
    out.write(reinterpret_cast<const char *>(values.data()), values.size()*sizeof(float));
    out.close(); need(bool(out), "Cannot save native audio evidence: " + path);
}

inline std::vector<float> resample_standalone(const std::vector<float> & source, int rate) {
    if (rate == sample_rate) return source;
    const int divisor = std::gcd(rate, sample_rate);
    const int input_stride = rate / divisor;
    const int phases = sample_rate / divisor;
    const double base = std::min(input_stride, phases) * 0.99;
    const float pi = float(std::acos(-1.0));
    struct filter { int begin; std::vector<float> weights; };
    std::vector<filter> bank(phases);
    for (int phase = 0; phase < phases; ++phase) {
        const double interval = double(phase) / phases;
        const int begin = int(std::floor((interval - 6 / base) * input_stride));
        const int end = int(std::ceil((interval + 6 / base) * input_stride));
        bank[phase].begin = begin;
        for (int tap = begin; tap <= end; ++tap) {
            const float t = std::clamp((float(tap) / input_stride - float(phase) / phases) * float(base),
                                       -6.0f, 6.0f);
            const float angle = t * pi;
            const float window = std::cos(angle / 12);
            bank[phase].weights.push_back((angle == 0 ? 1 : std::sin(angle) / angle) *
                                          window * window * float(base / input_stride));
        }
    }
    const size_t count = (source.size() * phases + input_stride - 1) / input_stride;
    std::vector<float> result(count);
    for (size_t output = 0; output < count; ++output) {
        const auto & kernel = bank[output % phases];
        const int64_t begin = int64_t(output / phases) * input_stride + kernel.begin;
        float value = 0;
        for (size_t i = 0; i < kernel.weights.size(); ++i) {
            const int64_t index = begin + int64_t(i);
            if (index >= 0 && size_t(index) < source.size())
                value += source[index] * kernel.weights[i];
        }
        result[output] = value;
    }
    return result;
}

inline float pcm16_roundtrip(float value) {
    return float(std::clamp(std::floor(double(value) * 32768.0), -32768.0, 32767.0) / 32768.0);
}

class logmel {
    using z = std::complex<double>;
    std::array<z,fft_size> roots;
    std::array<float,fft_size> window;
    int mel_bins;
    std::vector<std::array<float,201>> filters;

    static double to_mel(double hz) {
        return hz < 1000.0 ? hz/(200.0/3.0) : 15.0+std::log(hz/1000.0)/(std::log(6.4)/27.0);
    }
    static double to_hz(double mel) {
        return mel < 15.0 ? mel*(200.0/3.0) : 1000.0*std::exp((mel-15.0)*(std::log(6.4)/27.0));
    }
    void fft(const z * input, int stride, z * out, int n) const {
        if (n==1) { out[0]=input[0]; return; }
        const int radix=n%2==0?2:5, m=n/radix;
        std::array<z,fft_size> temporary;
        for(int r=0;r<radix;++r) fft(input+r*stride,stride*radix,temporary.data()+r*m,m);
        for(int k=0;k<n;++k) {
            z sum(0,0);
            for(int r=0;r<radix;++r) sum+=temporary[r*m+k%m]*roots[(r*k*(fft_size/n))%fft_size];
            out[k]=sum;
        }
    }
public:
    explicit logmel(int bins=128) : mel_bins(bins), filters(bins) {
        need(bins==80 || bins==128,"Expected 80 or 128 Whisper mel bins");
        const double pi=std::acos(-1.0);
        for(int i=0;i<fft_size;++i) {
            roots[i]=std::polar(1.0,-2*pi*i/fft_size);
            window[i]=float(0.5*(1-std::cos(2*pi*i/fft_size)));
        }
        std::vector<double> hz(mel_bins+2);
        for(int i=0;i<mel_bins+2;++i) hz[i]=to_hz(to_mel(8000.0)*i/(mel_bins+1));
        for(int m=0;m<mel_bins;++m) for(int k=0;k<=fft_size/2;++k) {
            double frequency=double(k)*sample_rate/fft_size;
            double lower=(frequency-hz[m])/(hz[m+1]-hz[m]);
            double upper=(hz[m+2]-frequency)/(hz[m+2]-hz[m+1]);
            filters[m][k]=float(std::max(0.0,std::min(lower,upper))*2.0/(hz[m+2]-hz[m]));
        }
    }

    std::vector<float> segment(const float * input, size_t length) const {
        need(length>0 && length<=segment_samples,"Invalid audio segment length");
        std::vector<float> padded(segment_samples,0.0f);
        std::copy(input,input+length,padded.begin());
        std::vector<float> result(size_t(mel_bins)*mel_frames);
        float maximum=-std::numeric_limits<float>::infinity();
        std::array<z,fft_size> frame, spectrum;
        std::array<float,201> power;
        // STFT center=True uses reflection at both edges of the padded 30s
        // segment. The final STFT frame is dropped, leaving exactly 3000.
        for(int t=0;t<mel_frames;++t) {
            for(int i=0;i<fft_size;++i) {
                int index=t*hop+i-fft_size/2;
                if(index<0) index=-index;
                if(index>=segment_samples) index=2*segment_samples-2-index;
                frame[i]=z(float(padded[index]*window[i]),0);
            }
            fft(frame.data(),1,spectrum.data(),fft_size);
            for(int k=0;k<=200;++k) {
                // torch.stft returns complex64 before abs().pow(2).
                const float re=float(spectrum[k].real()), im=float(spectrum[k].imag());
                const float magnitude=std::hypot(re,im);
                power[k]=magnitude*magnitude;
            }
            for(int m=0;m<mel_bins;++m) {
                float sum=0;
                for(int k=0;k<=200;++k) sum+=power[k]*filters[m][k];
                float value=std::log10(std::max(sum,1e-10f));
                result[size_t(m)*mel_frames+t]=value;maximum=std::max(maximum,value);
            }
        }
        for(auto & x:result) x=(std::max(x,maximum-8.0f)+4.0f)/4.0f;
        return result;
    }
};

inline std::vector<int64_t> timestamp_groups(int64_t count,double duration,double interval,double seconds_per_token=0.1) {
    need(count>0 && duration>0 && std::isfinite(duration) && interval>0 && std::isfinite(interval),"Invalid audio timestamp grouping");
    need(std::isfinite(seconds_per_token) && seconds_per_token>0,"Invalid checkpoint audio token duration");
    duration=std::min(duration,count*seconds_per_token);
    const int64_t effective=std::max<int64_t>(1,std::min<int64_t>(count,std::ceil(duration/seconds_per_token-1e-9)));
    const int64_t groups=std::max<int64_t>(1,std::ceil(duration*(1/interval)-1e-9));
    std::vector<int64_t> sizes(groups,effective/groups);
    const int64_t remainder=effective%groups;
    if(remainder) for(int64_t i=1;i<=remainder;++i) ++sizes[std::min<int64_t>(groups-1,std::floor(i*(double(groups)/remainder))-1)];
    sizes.back()+=count-effective;
    return sizes;
}
} // namespace wemm_audio

namespace wemm_audio {
// Release-specific Whisper + two-layer BERT QFormer. All graph operations and
// model weights are native ggml. BF16 mode rounds at PyTorch operation boundaries
// while retaining F32 accumulation; it is independent of the LLM's quantization.
class encoder {
    gguf_context * file=nullptr;
    ggml_context * weights=nullptr;
    ggml_backend_buffer_t weight_buffer=nullptr;
    ggml_backend_t gpu=nullptr, cpu=nullptr;
    ggml_backend_sched_t scheduler=nullptr;
    ggml_context * graph_context=nullptr;
    ggml_cgraph * graph=nullptr;
    ggml_tensor * input=nullptr,*output=nullptr;
    std::unordered_map<std::string,ggml_tensor *> stages;
    bool bf16;
    int audio_dim=0, encoder_layers=0, encoder_heads=0;
    int qformer_dim=0, qformer_layers=0, qformer_heads=0, output_dim=0;
    audio_protocol protocol;

    ggml_tensor * w(const std::string & name) {
        std::string compact=name;
        const std::string prefix="qformer.bert.";
        if(compact.rfind(prefix,0)==0) compact.replace(0,prefix.size(),"qf.");
        auto * result=ggml_get_tensor(weights,("a."+compact).c_str());
        need(result!=nullptr,"Missing audio weight: "+name);return result;
    }
    ggml_tensor * rounded(ggml_tensor * x) {
        return bf16 ? ggml_cast(graph_context,ggml_cast(graph_context,x,GGML_TYPE_BF16),GGML_TYPE_F32) : x;
    }
    ggml_tensor * matmul(ggml_tensor * a,ggml_tensor * b) {
        auto * result=ggml_mul_mat(graph_context,a,b);
        ggml_prec_set_acc(result,GGML_PREC_F32);
        ggml_prec_set_src(result,GGML_PREC_F32,1);
        return result;
    }
    ggml_tensor * linear(ggml_tensor * x,const std::string & name,bool bias=true) {
        auto * result=matmul(w(name+".weight"),x);
        if(bias) result=ggml_add(graph_context,result,w(name+".bias"));
        return rounded(result);
    }
    ggml_tensor * norm(ggml_tensor * x,const std::string & name,float epsilon) {
        auto * result=ggml_norm(graph_context,x,epsilon);
        result=ggml_mul(graph_context,result,w(name+".weight"));
        return rounded(ggml_add(graph_context,result,w(name+".bias")));
    }
    ggml_tensor * attention(ggml_tensor * q,ggml_tensor * k,ggml_tensor * v,
                            int heads,bool pre_scale) {
        auto * c=graph_context;
        const int64_t dim=q->ne[0],nq=q->ne[1],nk=k->ne[1],batch=q->ne[2],dh=dim/heads;
        if(pre_scale) q=rounded(ggml_scale(c,q,1.0f/std::sqrt(float(dh))));
        q=ggml_permute(c,ggml_reshape_4d(c,q,dh,heads,nq,batch),0,2,1,3);
        k=ggml_permute(c,ggml_reshape_4d(c,k,dh,heads,nk,batch),0,2,1,3);
        v=ggml_cont(c,ggml_permute(c,ggml_reshape_4d(c,v,dh,heads,nk,batch),1,2,0,3));
        auto * scores=rounded(matmul(k,q));
        if(!pre_scale) scores=rounded(ggml_scale(c,scores,1.0f/std::sqrt(float(dh))));
        auto * probabilities=rounded(ggml_soft_max(c,scores));
        auto * context=rounded(matmul(v,probabilities));
        context=ggml_cont(c,ggml_permute(c,context,0,2,1,3));
        return ggml_reshape_3d(c,context,dim,nq,batch);
    }
    void stage(ggml_tensor * tensor,const std::string & name) {
        ggml_set_name(tensor,name.c_str());ggml_set_output(tensor);stages[name]=tensor;
    }
    void build() {
        ggml_init_params p{ggml_tensor_overhead()*8192+ggml_graph_overhead_custom(8192,false),nullptr,true};
        graph_context=ggml_init(p);need(graph_context,"Cannot allocate audio graph metadata");
        auto * c=graph_context;graph=ggml_new_graph_custom(c,8192,false);
        input=ggml_new_tensor_2d(c,GGML_TYPE_F32,3000,protocol.mel_bins);
        ggml_set_name(input,"audio_mel");ggml_set_input(input);
        auto * cur=rounded(input);
        for(int conv=1;conv<=2;++conv) {
            const std::string name="conv"+std::to_string(conv);
            cur=ggml_conv_1d_ph(c,w(name+".weight"),cur,conv==1?1:2,1);
            cur=rounded(ggml_add(c,cur,w(name+".bias")));
            cur=rounded(ggml_gelu_erf(c,cur));
        }
        cur=ggml_cont(c,ggml_transpose(c,cur));
        stage(cur,"conv_out");
        cur=rounded(ggml_add(c,cur,ggml_cast(c,w("embed_positions.weight"),GGML_TYPE_F32)));
        for(int layer=0;layer<encoder_layers;++layer) {
            const auto prefix="layers."+std::to_string(layer);
            auto * residual=cur;
            auto * normalized=norm(cur,prefix+".self_attn_layer_norm",1e-5f);
            auto * q=linear(normalized,prefix+".self_attn.q_proj");
            auto * k=linear(normalized,prefix+".self_attn.k_proj",false);
            auto * v=linear(normalized,prefix+".self_attn.v_proj");
            auto * attn=attention(q,k,v,encoder_heads,true);
            cur=rounded(ggml_add(c,residual,linear(attn,prefix+".self_attn.out_proj")));
            residual=cur;
            cur=norm(cur,prefix+".final_layer_norm",1e-5f);
            cur=rounded(ggml_gelu_erf(c,linear(cur,prefix+".fc1")));
            cur=rounded(ggml_add(c,residual,linear(cur,prefix+".fc2")));
            if(layer==0 || layer==encoder_layers/2-1 || layer==encoder_layers-1) stage(cur,"encoder_layer_"+std::to_string(layer));
        }
        cur=norm(cur,"layer_norm",1e-5f);stage(cur,"whisper_out");
        cur=ggml_cont(c,cur);
        auto * speech=ggml_cont(c,ggml_view_3d(c,cur,audio_dim,protocol.window_frames,protocol.windows,
            cur->nb[1],cur->nb[1]*protocol.stride_frames,0));
        auto * query=ggml_repeat_4d(c,ggml_cast(c,w("q_tokens"),GGML_TYPE_F32),qformer_dim,1,protocol.windows,1);
        query=norm(query,"qformer.bert.embeddings.LayerNorm",1e-12f);
        for(int layer=0;layer<qformer_layers;++layer) {
            const std::string prefix="qformer.bert.encoder.layer."+std::to_string(layer);
            for(const std::string kind:{"attention","crossattention"}) {
                auto * residual=query;
                auto * context=kind=="attention"?query:speech;
                auto * q=linear(query,prefix+"."+kind+".self.query");
                auto * k=linear(context,prefix+"."+kind+".self.key");
                auto * v=linear(context,prefix+"."+kind+".self.value");
                query=attention(q,k,v,qformer_heads,false);
                query=linear(query,prefix+"."+kind+".output.dense");
                query=norm(rounded(ggml_add(c,query,residual)),prefix+"."+kind+".output.LayerNorm",1e-12f);
            }
            auto * residual=query;
            query=rounded(ggml_gelu_erf(c,linear(query,prefix+".intermediate_query.dense")));
            query=linear(query,prefix+".output_query.dense");
            query=norm(rounded(ggml_add(c,query,residual)),prefix+".output_query.LayerNorm",1e-12f);
            stage(query,"qformer_layer_"+std::to_string(layer));
        }
        output=ggml_cont(c,ggml_reshape_2d(c,linear(query,"audio_proj"),output_dim,protocol.windows));
        stage(output,"audio_embeddings");ggml_build_forward_expand(graph,output);
        need(ggml_backend_sched_alloc_graph(scheduler,graph),"Cannot allocate native audio graph");
    }
public:
    encoder(const std::string & path,bool use_gpu,int threads,bool emulate_bf16=true):bf16(emulate_bf16) {
        cpu=ggml_backend_init_by_type(GGML_BACKEND_DEVICE_TYPE_CPU,nullptr);
        need(cpu,"No native CPU backend");ggml_backend_cpu_set_n_threads(cpu,threads);
        if(use_gpu) {
            gpu=ggml_backend_init_by_type(GGML_BACKEND_DEVICE_TYPE_GPU,nullptr);
            need(gpu,"GPU audio requested but no native GPU backend");
        }
        file=gguf_init_from_file(path.c_str(),{true,&weights});need(file && weights,"Cannot read audio GGUF");
        const auto arch=gguf_find_key(file,"general.architecture");
        need(arch>=0 && std::string(gguf_get_val_str(file,arch))=="wemm_audio","Unexpected audio GGUF architecture");
        need(gguf_get_n_tensors(file)>0,"Empty audio GGUF");
        const auto config_key=gguf_find_key(file,"wemm.audio.config");
        need(config_key>=0,"Missing WeMM audio configuration");
        const auto config=json::parse(gguf_get_val_str(file,config_key));
        protocol=protocol_from_config(config);
        const auto qformer=config.at("qformer_config");
        audio_dim=config.at("d_model").get<int>();encoder_layers=config.at("encoder_layers").get<int>();
        encoder_heads=config.at("encoder_attention_heads").get<int>();
        qformer_dim=qformer.at("hidden_size").get<int>();qformer_layers=qformer.at("num_hidden_layers").get<int>();
        qformer_heads=qformer.at("num_attention_heads").get<int>();output_dim=qformer.at("out_hidden_size").get<int>();
        need(audio_dim>0 && encoder_layers>0 && encoder_heads>0 && audio_dim%encoder_heads==0 &&
             qformer_dim>0 && qformer_layers>0 && qformer_heads>0 && qformer_dim%qformer_heads==0 && output_dim>0 &&
             (protocol.mel_bins==80 || protocol.mel_bins==128) &&
             config.at("max_source_positions")==1500 && qformer.at("query_length")==1,
             "Unsupported Whisper/QFormer architecture in audio GGUF");
        weight_buffer=ggml_backend_alloc_ctx_tensors(weights,gpu?gpu:cpu);
        need(weight_buffer,"Cannot allocate native audio weights");
        ggml_backend_buffer_set_usage(weight_buffer,GGML_BACKEND_BUFFER_USAGE_WEIGHTS);
        std::ifstream stream(path,std::ios::binary);
        std::vector<char> buffer;
        for(int64_t i=0;i<gguf_get_n_tensors(file);++i) {
            auto * tensor=ggml_get_tensor(weights,gguf_get_tensor_name(file,i));
            const size_t n=ggml_nbytes(tensor);buffer.resize(n);
            stream.seekg(gguf_get_data_offset(file)+gguf_get_tensor_offset(file,i));
            stream.read(buffer.data(),n);need(bool(stream),"Truncated audio GGUF tensor");
            ggml_backend_tensor_set(tensor,buffer.data(),0,n);
        }
        ggml_backend_t backends[]={gpu?gpu:cpu,cpu};
        scheduler=ggml_backend_sched_new(backends,nullptr,gpu?2:1,8192,false,true);
        need(scheduler,"Cannot create native audio scheduler");build();
    }
    encoder(const encoder &)=delete;
    bool bf16_rounding() const { return bf16; }
    int embedding_size() const { return output_dim; }
    ~encoder() {
        if(scheduler) ggml_backend_sched_free(scheduler);
        if(graph_context) ggml_free(graph_context);
        if(weight_buffer) ggml_backend_buffer_free(weight_buffer);
        if(weights) ggml_free(weights);
        if(file) gguf_free(file);
        if(gpu) ggml_backend_free(gpu);
        if(cpu) ggml_backend_free(cpu);
    }
    std::vector<float> encode(const std::vector<float> & mel,const std::string & diagnostic="") {
        need(mel.size()==size_t(protocol.mel_bins)*3000,"Invalid checkpoint mel segment size");
        ggml_backend_tensor_set(input,mel.data(),0,mel.size()*sizeof(float));
        need(ggml_backend_sched_graph_compute(scheduler,graph)==GGML_STATUS_SUCCESS,"Native audio graph compute failed");
        ggml_backend_sched_synchronize(scheduler);
        std::vector<float> result(output_dim*protocol.windows);
        ggml_backend_tensor_get(output,result.data(),0,result.size()*sizeof(float));
        need(std::all_of(result.begin(),result.end(),[](float v){return std::isfinite(v);}),"Nonfinite native audio embeddings");
        if(!diagnostic.empty()) for(const auto & stage:stages) {
            std::vector<float> data(ggml_nelements(stage.second));
            ggml_backend_tensor_get(stage.second,data.data(),0,data.size()*sizeof(float));
            write_floats(diagnostic+"-"+stage.first+".f32",data);
        }
        return result;
    }
};
} // namespace wemm_audio
