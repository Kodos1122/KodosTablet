export PREFIX=/data/data/com.termux/files/usr HOME=/data/data/com.termux/files/home
export PATH=$PREFIX/bin LD_LIBRARY_PATH=$PREFIX/lib TMPDIR=$PREFIX/tmp
cd $HOME
apt-get install -y proot-distro 2>&1 | tail -1
proot-distro install ubuntu 2>&1 | tail -3
proot-distro login ubuntu -- sh -c 'uname -m; apt-get update >/dev/null 2>&1; apt-get install -y nodejs npm curl ca-certificates >/dev/null 2>&1; node -v; npm i -g @anthropic-ai/claude-code 2>&1 | tail -2; s=$(date +%s%N); claude --version; e=$(date +%s%N); echo "claude --version ms $(( (e-s)/1000000 ))"'
