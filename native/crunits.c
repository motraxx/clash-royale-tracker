#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <unistd.h>
#include <sys/uio.h>

typedef struct { uint64_t start, end; } Region;
static int parse_maps(pid_t pid, Region **out, size_t *n) {
    char fn[64]; snprintf(fn,sizeof fn,"/proc/%d/maps",pid);
    FILE *f=fopen(fn,"r"); if(!f) return -1;
    char line[1024]; size_t cap=0; *n=0; *out=NULL;
    while(fgets(line,sizeof line,f)){
        unsigned long long s,e; char perms[8]; char path[256]="";
        int got=sscanf(line,"%llx-%llx %7s %*s %*s %*s %255[^\n]",&s,&e,perms,path);
        if(got<3) continue;
        if(perms[0]!='r'||perms[1]!='w') continue;
        if(!strstr(path,"scudo:primary")) continue;
        if(*n==cap){cap=cap?cap*2:128;*out=realloc(*out,cap*sizeof(Region));}
        Region*r=&(*out)[(*n)++]; r->start=s; r->end=e;
    }
    fclose(f); return 0;
}
static ssize_t rd(pid_t pid, uint64_t a, void *b, size_t l){struct iovec lo={b,l},re={(void*)(uintptr_t)a,l};return process_vm_readv(pid,&lo,1,&re,1,0);}
static uint64_t untag(uint64_t q){return q & 0x00ffffffffffffffULL;}

static void robust_read(pid_t pid, uint64_t a, uint8_t *buf, size_t want, size_t *got_out) {
    ssize_t got = rd(pid, a, buf, want);
    if (got == (ssize_t)want) { *got_out = want; return; }
    if (got > 0) {
        // complete the remaining bytes page by page
        size_t off = (size_t)got;
        for (; off < want; ) {
            size_t n = want - off > 4096 ? 4096 : want - off;
            ssize_t g = rd(pid, a + off, buf + off, n);
            if (g != (ssize_t)n) memset(buf + off, 0, n);
            off += n;
        }
        *got_out = want;
        return;
    }
    for (size_t off = 0; off < want; ) {
        size_t n = want - off > 4096 ? 4096 : want - off;
        ssize_t g = rd(pid, a + off, buf + off, n);
        if (g != (ssize_t)n) memset(buf + off, 0, n);
        off += n;
    }
    *got_out = want;
}

static int region_contains(pid_t pid, Region *r, const uint8_t *needle) {
    const size_t CHUNK=1<<20;
    uint8_t *buf=malloc(CHUNK+16);
    int found=0;
    for(uint64_t a=r->start; a<r->end && !found; ){
        size_t want=(r->end-a>CHUNK)?CHUNK:(size_t)(r->end-a);
        size_t got=0; robust_read(pid,a,buf,want,&got);
        if(got==0){ a+=want; continue; }
        for(ssize_t o=0; o+8<= (ssize_t)got; o+=8){
            if(memcmp(buf+o,needle,8)==0){found=1;break;}
        }
        a+=got;
    }
    free(buf);
    return found;
}

typedef struct { uint64_t start, end; } MapRange;

static int map_known(MapRange *known, size_t nk, uint64_t s, uint64_t e) {
    for (size_t i=0;i<nk;i++) if (known[i].start==s && known[i].end==e) return 1;
    return 0;
}
static int region_in_list(Region *regs, size_t nr, uint64_t s, uint64_t e) {
    for (size_t i=0;i<nr;i++) if (regs[i].start<=s && regs[i].end>=e) return 1;
    return 0;
}

// Scan scudo:primary maps not yet tested for the needle; add matching maps to regs.
static int discover_regions(pid_t pid, Region **regs_io, size_t *nr_io, const uint8_t *needle,
                            MapRange **known_io, size_t *nk_io, int rescan_all, int verbose) {
    Region *all=NULL; size_t na=0;
    if(parse_maps(pid,&all,&na)) return 0;
    Region *regs=*regs_io; size_t nr=*nr_io;
    MapRange *known=*known_io; size_t nk=*nk_io;
    int added=0;
    for(size_t i=0;i<na;i++){
        Region *r=&all[i];
        if(rescan_all){
            // periodic rescan retests maps that previously did not contain the needle
            if(region_in_list(regs,nr,r->start,r->end)) continue;
            int hit = region_contains(pid,r,needle);
            if(hit){
                regs=realloc(regs,(nr+1)*sizeof(Region));
                regs[nr].start=r->start; regs[nr].end=r->end; nr++;
                added++;
            }
        } else {
            if(map_known(known,nk,r->start,r->end)) continue;
            known=realloc(known,(nk+1)*sizeof(MapRange));
            known[nk].start=r->start; known[nk].end=r->end; nk++;
            if(region_in_list(regs,nr,r->start,r->end)) continue;
            if(region_contains(pid,r,needle)){
                regs=realloc(regs,(nr+1)*sizeof(Region));
                regs[nr].start=r->start; regs[nr].end=r->end; nr++;
                added++;
            }
        }
    }
    if(verbose && added) fprintf(stderr,"crunits: +%d region(s), total %zu\n",added,nr);
    free(all);
    *regs_io=regs; *nr_io=nr; *known_io=known; *nk_io=nk;
    return added;
}

int main(int argc, char **argv) {
    if(argc<2){fprintf(stderr,"usage: %s <pid> [interval_ms]\n",argv[0]);return 2;}
    pid_t pid=atoi(argv[1]);
    int interval=argc>2?atoi(argv[2]):200;
    if(interval<50) interval=50;
    uint64_t VT=0x7b85e17d50ULL;
    if(argc>3){
        unsigned long long v=strtoull(argv[3],NULL,16);
        if(v!=0) VT=(uint64_t)v;
    }
    uint8_t needle[8]; memcpy(needle,&VT,8);
    Region *regs=NULL; size_t nr=0;
    MapRange *known=NULL; size_t nk=0;
    while(nr==0){
        if(discover_regions(pid,&regs,&nr,needle,&known,&nk,1,0)>0) break;
        usleep(1200*1000);
    }
    fprintf(stderr,"crunits: watching %zu region(s)\n", nr);
    const size_t CHUNK=1<<20;
    uint8_t *buf=malloc(CHUNK+16);
    uint64_t cycle=0;
    for(;;){
        if(cycle%20==0){
            // newly mapped regions
            discover_regions(pid,&regs,&nr,needle,&known,&nk,0,0);
        }
        if(cycle>0 && cycle%600==0){
            // occasional full recheck (a health component may appear in a previously empty region)
            discover_regions(pid,&regs,&nr,needle,&known,&nk,1,0);
        }
        if(cycle%10==0 && rd(pid,regs[0].start,buf,8)<=0) break;
        printf("B\n");
        int count=0;
        for(size_t ri=0; ri<nr; ri++){
            Region *r=&regs[ri];
            for(uint64_t a=r->start; a<r->end; ){
                size_t want=(r->end-a>CHUNK)?CHUNK:(size_t)(r->end-a);
                size_t got=0; robust_read(pid,a,buf,want,&got);
                if(got==0){ a+=want; continue; }
                for(ssize_t o=0; o+8<= (ssize_t)got; o+=8){
                    if(memcmp(buf+o,needle,8)!=0) continue;
                    uint64_t H=a+(uint64_t)o;
                    uint8_t obj[56];
                    if(rd(pid,H,obj,sizeof obj)!=(ssize_t)sizeof obj) continue;
                    uint64_t owner=untag(*(uint64_t*)(obj+8));
                    if(owner<0x10000) continue;
                    uint32_t cur=*(uint32_t*)(obj+0x10), mx=*(uint32_t*)(obj+0x14);
                    if(mx==0 || mx>50000 || cur>mx) continue;
                    uint8_t ent[16]; uint32_t team=0, lvl=0;
                    if(rd(pid,owner+0x9c,&team,4)!=4) continue;
                    if(rd(pid,owner+0x148,&lvl,4)!=4) continue;
                    uint32_t pos[4];
                    if(rd(pid,owner+0xa0,pos,sizeof pos)!=(ssize_t)sizeof pos) continue;
                    uint32_t x=pos[0], y=pos[1];
                    if(team>1) continue;
                    if(x==0 || x>=18000 || y==0 || y>=32000) continue;
                    printf("U %llx %llx %u %u %u %u %u %u\n",
                        (unsigned long long)H,(unsigned long long)owner,cur,mx,x,y,team,lvl);
                    count++;
                    if(count>120) break;
                }
                if(count>120) break;
                a+=got;
            }
            if(count>120) break;
        }
        printf("E\n");
        fflush(stdout);
        cycle++;
        usleep(interval*1000);
    }
    return 0;
}
