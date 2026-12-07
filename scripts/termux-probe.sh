export PREFIX=/data/data/com.termux/files/usr HOME=/data/data/com.termux/files/home
export PATH=$PREFIX/bin LD_LIBRARY_PATH=$PREFIX/lib TMPDIR=$PREFIX/tmp
cd $HOME
proot-distro login ubuntu -- sh -c 'cat > /root/c.sh' < /data/local/tmp/c.sh
proot-distro login ubuntu -- sh /root/c.sh < /dev/null
